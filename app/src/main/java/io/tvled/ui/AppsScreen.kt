@file:OptIn(ExperimentalTvMaterial3Api::class)

package io.tvled.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import io.tvled.data.PauseScene
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.tvled.R

/** Apps with a scene of their own: ◀ ▶ pick "as usual" or a scene for each. */
@Composable
fun AppsScreen(vm: AppViewModel) {
    LaunchedEffect(Unit) { vm.loadApps() }
    val apps by vm.apps.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val first = remember { FocusRequester() }
    LaunchedEffect(apps != null) { if (!apps.isNullOrEmpty()) runCatching { first.requestFocus() } }

    Column(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 40.dp)) {
        Text(stringResource(R.string.apps), style = MaterialTheme.typography.displaySmall)
        Gap(6)
        Text(stringResource(R.string.apps_help), color = Muted, style = MaterialTheme.typography.bodyLarge)
        Gap(20)
        val list = apps
        if (list == null) {
            Text(stringResource(R.string.apps_loading), color = Muted, style = MaterialTheme.typography.titleMedium)
        } else {
            LazyColumn(
                Modifier.widthIn(max = 900.dp).fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 8.dp),
                verticalArrangement = RowGap,
            ) {
                itemsIndexed(list, key = { _, a -> a.pkg }) { i, app ->
                    val scene = s.appScenes[app.pkg]
                    ValueRow(
                        title = app.label,
                        value = stringResource(scene?.title ?: R.string.apps_as_usual),
                        hint = if (scene == null) null else stringResource(R.string.apps_scene_hint),
                        modifier = if (i == 0) Modifier.focusRequester(first) else Modifier,
                        leading = { AppIcon(app.pkg, scene) },
                    ) { d -> vm.stepApp(app.pkg, d) }
                }
            }
        }
    }
}

/**
 * The app's own icon; with a scene, the scene plays in a dot at its corner. An icon that can't be read: the scene's
 * swatch alone, or the TV glyph.
 */
@Composable
private fun AppIcon(pkg: String, scene: PauseScene?) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        }
    }
    Box(Modifier.size(32.dp)) {
        val bmp = icon
        if (bmp != null) Image(bmp, contentDescription = null, Modifier.size(30.dp).clip(RoundedCornerShape(7.dp)))
        else Glyph(Glyphs.Tv, dim = true)
        if (scene != null) Box(Modifier.align(Alignment.BottomEnd).offset(x = 5.dp, y = 5.dp).scale(0.7f)) {
            SceneSwatch(scene) {}
        }
    }
}
