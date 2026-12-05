package io.tvled.update

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import javax.net.ssl.SSLException

/**
 * Updates from GitHub's releases. Once a week (UpdateJob), and on OK on the *Updates* row, the latest release is
 * looked up; a newer one's TV-LED.apk is downloaded and checked (GitHub's size and SHA-256, a newer version, the
 * project's key), then handed on OK to Android's installer, which asks before installing.
 *
 * Only the APK from the releases (signed with the project's key, [RELEASE_CERT]) downloads anything: a build made on a
 * computer has its own key, which Android wouldn't let the release replace, so it's only told that a new version is
 * out, and only when asked.
 */
object Updates {
    private const val TAG = "Updates"
    private const val REPO = "adolfaka/tv-led"
    private const val LATEST = "https://api.github.com/repos/$REPO/releases/latest"

    // The only place the APK may come from: this repository's releases (github.com redirects to its download host).
    private const val RELEASES = "https://github.com/$REPO/releases/download/"

    /**
     * The release key's certificate, as `apksigner verify --print-certs` shows its SHA-256: only APKs signed with it
     * come in.
     */
    const val RELEASE_CERT = "b6d363b5144df25513f8250c90fd9f32ad507da7fadadaf171d22bf47ea41f06"

    private const val ASSET = "TV-LED.apk"
    private const val MAX_SIZE = 50L shl 20 // the APK is about 3 MB
    private const val WEEK = 7 * 24 * 3600_000L
    private const val JOB = 4100
    const val ACTION_STATUS = "io.tvled.UPDATE_STATUS"

    enum class Kind { NONE, CHECKING, CURRENT, BUILD, DOWNLOADING, READY, FAILED }

    /** What the last check found. `file`: the download that's ready; `refused`: an upload found not to fit. */
    data class State(
        val kind: Kind = Kind.NONE,
        val version: String = "",
        val offline: Boolean = false,
        val at: Long = 0,
        val file: String = "",
        val refused: String = "",
    ) {
        val busy get() = kind == Kind.CHECKING || kind == Kind.DOWNLOADING

        /** No check for over a week (no network for the week's, or a build made on a computer). */
        val stale get() = System.currentTimeMillis() - at > WEEK + 24 * 3600_000L
    }

    private val lock = Any()
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var releaseKey: Boolean? = null

    /** At the app's start: the saved state, and the week's check. */
    fun init(c: Context) {
        val saved = load(c)
        // A check stopped with its process is over.
        _state.value = if (saved.busy) saved.copy(kind = Kind.NONE) else saved
        schedule(c)
    }

    /** Signed with the release key, so it can take the next release. */
    fun takesReleases(c: Context): Boolean = releaseKey ?: run {
        val is_ = RELEASE_CERT.isNotEmpty() && runCatching {
            @Suppress("DEPRECATION")
            RELEASE_CERT == cert(c.packageManager.getPackageInfo(c.packageName, PackageManager.GET_SIGNATURES))
        }.getOrDefault(false)
        releaseKey = is_
        is_
    }

    fun installedVersion(c: Context): String =
        runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull().orEmpty()

    /** A download ready to install, still newer than this app. */
    fun ready(c: Context, s: State = state.value) =
        s.kind == Kind.READY && Versions.compare(s.version, installedVersion(c)) > 0

    /** The week's check, as a job that waits for the network and survives restarts (scheduled once). */
    private fun schedule(c: Context) {
        if (!takesReleases(c)) return
        val scheduler = c.getSystemService(JobScheduler::class.java) ?: return
        if (scheduler.getPendingJob(JOB) != null) return
        // A failed check (no network, GitHub's hourly limit) tries again in 30 minutes, then 1 hour, 2…
        scheduler.schedule(
            JobInfo.Builder(JOB, ComponentName(c, UpdateJob::class.java))
                .setPeriodic(WEEK)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .setBackoffCriteria(30 * 60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build(),
        )
    }

    // ---- state ----

    private fun stateFile(c: Context) = File(c.filesDir, "update.json")

    /** Where downloads wait: not the cache, which Android empties first when storage runs low. */
    private fun dir(c: Context) = File(c.noBackupFilesDir, "update")

    private fun load(c: Context): State = runCatching {
        val o = JSONObject(stateFile(c).readText())
        State(
            kind = runCatching { Kind.valueOf(o.optString("kind")) }.getOrDefault(Kind.NONE),
            version = o.optString("version"),
            offline = o.optBoolean("offline"),
            at = o.optLong("at"),
            file = o.optString("file"),
            refused = o.optString("refused"),
        )
    }.getOrDefault(State())

    private fun set(c: Context, s: State) {
        _state.value = s
        val o = JSONObject()
            .put("kind", s.kind.name).put("version", s.version).put("offline", s.offline)
            .put("at", s.at).put("file", s.file).put("refused", s.refused)
        val f = stateFile(c)
        val tmp = File(f.path + ".tmp")
        runCatching { tmp.writeText(o.toString()); tmp.renameTo(f) }
    }

    private fun set(c: Context, kind: Kind, version: String, offline: Boolean = false) =
        set(c, state.value.copy(kind = kind, version = version, offline = offline, at = System.currentTimeMillis()))

    // ---- check and download ----

    /**
     * Looks for a newer release and, on the APK from the releases, downloads and checks it. Off the main thread.
     * True when it failed in a way worth trying again soon (the network, GitHub).
     */
    fun check(c: Context): Boolean = synchronized(lock) {
        val before = state.value
        var version = ""
        try {
            set(c, Kind.CHECKING, "")
            val body = get(LATEST)
            if (body == null) { // no release yet
                set(c, Kind.CURRENT, installedVersion(c))
                return false
            }
            val release = JSONObject(body)
            version = releaseVersion(release)
            val installed = installedVersion(c)
            Log.i(TAG, "latest release $version, installed $installed")
            if (Versions.compare(version, installed) <= 0) {
                set(c, Kind.CURRENT, version)
                return false
            }
            if (!takesReleases(c)) { // a build made on a computer: its own key
                set(c, Kind.BUILD, version)
                return false
            }
            val (url, digest, size) = releaseApk(release)
            // One name per upload: an asset replaced under the same tag is fetched again.
            val name = "TV-LED-$version-${Integer.toHexString((digest + size).hashCode())}.apk"
            if (name == before.refused) { // this upload was already found not to fit
                set(c, Kind.FAILED, version)
                return false
            }
            val apk = File(dir(c), name)
            if (!apk.exists()) {
                set(c, Kind.DOWNLOADING, version)
                download(url, digest, size, apk)
                Log.i(TAG, "downloaded $version (${apk.length() / 1024} KB), size and SHA-256 as GitHub's")
            }
            misfit(c, apk)?.let { wrong ->
                Log.w(TAG, "$version's $ASSET $wrong")
                apk.delete()
                set(c, state.value.copy(kind = Kind.FAILED, version = version, offline = false, refused = name,
                    at = System.currentTimeMillis()))
                return false
            }
            deleteDownloads(c, keep = apk) // older ones, never installed
            set(c, state.value.copy(kind = Kind.READY, version = version, offline = false, file = name,
                at = System.currentTimeMillis()))
            Log.i(TAG, "$version ready")
            false
        } catch (e: Exception) {
            Log.w(TAG, "check failed", e)
            if (ready(c, before) && File(dir(c), before.file).isFile) {
                set(c, before) // the one downloaded before can still be installed
            } else {
                set(c, Kind.FAILED, version, offline = e.offline())
            }
            true
        }
    }

    /** The version of a `releases/latest` answer: its tag without the "v". */
    internal fun releaseVersion(release: JSONObject): String =
        release.optString("tag_name").removePrefix("v").removePrefix("V")
            .ifEmpty { throw IOException("the latest release has no tag") }

    /** TV-LED.apk in a release: where it is, GitHub's "sha256:…" of it, and its size. */
    internal data class ReleaseApk(val url: String, val digest: String, val size: Long)

    /** The release's APK, only from this repository's releases and of a sane size. */
    internal fun releaseApk(release: JSONObject): ReleaseApk {
        val assets = release.optJSONArray("assets")
        val asset = (0 until (assets?.length() ?: 0)).mapNotNull { assets?.optJSONObject(it) }
            .firstOrNull { it.optString("name") == ASSET }
            ?: throw IOException("$ASSET isn't in release ${release.optString("tag_name")}")
        val apk = ReleaseApk(asset.optString("browser_download_url"), asset.optString("digest"), asset.optLong("size"))
        if (!apk.url.startsWith(RELEASES) || apk.size <= 0 || apk.size > MAX_SIZE) {
            throw IOException("unexpected $ASSET: ${apk.url}, ${apk.size} bytes")
        }
        return apk
    }

    private fun Exception.offline() = this is UnknownHostException || this is SocketException ||
        this is SocketTimeoutException || this is SSLException

    private fun deleteDownloads(c: Context, keep: File?) {
        dir(c).listFiles()?.filter { it != keep }?.forEach { it.delete() }
    }

    /** Once this app is replaced: the downloads go, and an update we installed is up to date. */
    fun cleanUp(c: Context): Unit = synchronized(lock) {
        deleteDownloads(c, null)
        val s = load(c)
        val installed = installedVersion(c)
        if (s.kind == Kind.READY && Versions.compare(s.version, installed) <= 0) {
            set(c, s.copy(kind = Kind.CURRENT, version = installed, file = "", at = System.currentTimeMillis()))
        } else {
            set(c, State()) // installed from a computer: unknown until the next check
        }
    }

    /** The APK into `to`, only if its size and SHA-256 are GitHub's ("sha256:…"). */
    private fun download(url: String, digest: String, size: Long, to: File) {
        to.parentFile?.mkdirs()
        val part = File(to.path + ".part")
        val sha = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val h = open(url)
        try {
            if (h.responseCode != 200) throw IOException("GitHub returned HTTP ${h.responseCode}")
            h.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buffer = ByteArray(16384)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > size) throw IOException("the download is larger than GitHub says")
                        sha.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                    }
                }
            }
            val badDigest = digest.startsWith("sha256:") && !digest.substring(7).equals(hex(sha.digest()), ignoreCase = true)
            if (total != size || badDigest) throw IOException("the download doesn't match GitHub's size or SHA-256")
            if (!part.renameTo(to)) throw IOException("couldn't save the update")
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            h.disconnect()
        }
    }

    /**
     * Why the downloaded APK can't update this app, or null if it can: it must be this app, newer, and signed with
     * the release key. A signature that can't be read here is left to Android's installer, which refuses another key.
     */
    @Suppress("DEPRECATION")
    private fun misfit(c: Context, apk: File): String? {
        val pm = c.packageManager
        val theirs = pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNATURES) ?: return "can't be read"
        val ours = pm.getPackageInfo(c.packageName, 0)
        if (theirs.packageName != c.packageName) return "is another app, ${theirs.packageName}"
        val name = theirs.versionName.orEmpty()
        if (theirs.versionCode < ours.versionCode || Versions.compare(name, ours.versionName.orEmpty()) <= 0) {
            return "isn't newer than this app: $name (${theirs.versionCode})"
        }
        val cert = cert(theirs)
        if (cert == null) Log.w(TAG, "couldn't read the APK's signature; Android's installer checks it")
        else if (cert != RELEASE_CERT) return "isn't signed with the project's key"
        return null
    }

    /** The SHA-256 of a package's one signing certificate; null when there's none, or more than one. */
    @Suppress("DEPRECATION")
    private fun cert(p: PackageInfo?): String? {
        val s = p?.signatures ?: return null
        if (s.size != 1) return null
        return hex(MessageDigest.getInstance("SHA-256").digest(s[0].toByteArray()))
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    // ---- install ----

    /**
     * Hands the downloaded APK to Android's installer, which asks first (and, the first time, to allow TV LED to
     * install apps). Off the main thread. A download that's gone comes again, and the next OK installs it.
     */
    fun install(c: Context): Unit = synchronized(lock) {
        val s = state.value
        if (!ready(c, s)) return
        val apk = File(dir(c), s.file)
        if (s.file.isEmpty() || !apk.isFile) {
            check(c)
            return
        }
        val installer = c.packageManager.packageInstaller
        try {
            // One at a time: a session an earlier OK left waiting (its question closed unanswered) goes.
            installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(c.packageName)
            params.setSize(apk.length())
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite(ASSET, 0, apk.length()).use { out ->
                        input.copyTo(out, 16384)
                        session.fsync(out)
                    }
                }
                val done = Intent(c, UpdateReceiver::class.java).setAction(ACTION_STATUS).putExtra("version", s.version)
                // Mutable: the installer adds its status.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(c, id, done, flags).intentSender)
            }
            Log.i(TAG, "installing ${s.version}")
        } catch (e: Exception) {
            Log.w(TAG, "install failed", e)
            set(c, Kind.FAILED, s.version)
        }
    }

    /** The installer's answer: it asks the person first, or says why it didn't install. */
    fun status(c: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val version = intent.getStringExtra("version").orEmpty()
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                try {
                    confirm?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Android's installer didn't open", e)
                    synchronized(lock) { set(c, Kind.FAILED, version) }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            // Cancelled on the installer's screen: still ready, for another try.
            PackageInstaller.STATUS_FAILURE_ABORTED -> Log.i(TAG, "install cancelled")
            else -> {
                Log.w(TAG, "not installed ($status): ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                synchronized(lock) { set(c, Kind.FAILED, version) }
            }
        }
    }

    // ---- HTTP ----

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "TV-LED")
    }

    /** The page's text; null on 404 (the repository has no release yet). */
    private fun get(url: String): String? {
        val h = open(url)
        h.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (h.responseCode == 404) return null
            if (h.responseCode != 200) throw IOException("GitHub returned HTTP ${h.responseCode}")
            return h.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            h.disconnect()
        }
    }
}

/** Version numbers: "1.10.0" vs "1.9", compared number by number, missing ones as 0. */
object Versions {
    fun compare(a: String, b: String): Int {
        val x = a.split('.', '-')
        val y = b.split('.', '-')
        for (i in 0 until maxOf(x.size, y.size)) {
            val p = x.getOrNull(i)?.let(::number) ?: 0
            val q = y.getOrNull(i)?.let(::number) ?: 0
            if (p != q) return p.compareTo(q)
        }
        return 0
    }

    private fun number(s: String) = s.takeWhile(Char::isDigit).toIntOrNull() ?: 0
}
