package io.tvled.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForegroundAppTest {
    @Test fun smartTube() = assertEquals(
        "org.smarttube.stable",
        // As a Yandex TV (YNDX-00092, Android 11) prints it.
        ForegroundApp.parse(
            "    mResumedActivity: ActivityRecord{d718aef u0 org.smarttube.stable/com.liskovsoft.smartyoutubetv2.tv.ui.playback.PlaybackActivity t8336}\n",
        ),
    )

    @Test fun shortActivityName() = assertEquals(
        "com.yandex.tv.home",
        ForegroundApp.parse("mResumedActivity: ActivityRecord{1a2b u0 com.yandex.tv.home/.MainActivity t12}"),
    )

    @Test fun nothing() = assertNull(ForegroundApp.parse(""))
}
