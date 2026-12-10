package io.tvled.capture

import io.tvled.capture.VideoPlane.State
import org.junit.Assert.assertEquals
import org.junit.Test

/** Lines as [VideoPlane.QUERY] prints them on a Yandex TV (YNDX-00092, Android 11), shortened. */
class VideoPlaneTest {
    private fun layer(name: String, flags: String, buffer: String) = """
        |+ BufferQueueLayer ($name)
        |      layerStack=   0, z=       -2, pos=(0,0), size=(1920,1080), isProtected=0, isOpaque=1, flags=$flags, tr=[0.00, 0.00][0.00, 0.00]
        |      activeBuffer=[$buffer], tr=[0.00, 0.00][0.00, 0.00] queued-frames=0, mRefreshPending=0, metadata={}
        |""".trimMargin()

    private val root = """
        |+ ContainerLayer (Root#0)
        |      layerStack=   0, z=        0, pos=(0,0), isProtected=0, isOpaque=0, flags=0x00000002, tr=[0.00, 0.00][0.00, 0.00]
        |      activeBuffer=[   0x   0:   0,Unknown/None], tr=[0.00, 0.00][0.00, 0.00] queued-frames=0
        |+ EffectLayer (Background for -SurfaceView - com.vk.tv/com.vk.tv.presentation.base.TvMainActivity#0)
        |      layerStack=   0, z=       -3, pos=(0,0), isProtected=0, isOpaque=0, flags=0x00000000, tr=[0.00, 0.00][0.00, 0.00]
        |      activeBuffer=[   0x   0:   0,Unknown/None], tr=[0.00, 0.00][0.00, 0.00] queued-frames=0
        |""".trimMargin()

    private val vk = "SurfaceView - com.vk.tv/com.vk.tv.presentation.base.TvMainActivity#0"
    private val plane = "|   629|    0|     uvm-dma|    1|1.000000|0|       0|   0    0 1920 1080|   0    0 3840 2160|      -1|\n"
    private val nv21 = "1920x1080:1920,Unknown 0x000011"
    private val none = "   0x   0:   0,Unknown/None"

    @Test fun vkPlaying() = assertEquals(State.OPEN, VideoPlane.parse(root + layer(vk, "0x00000002", nv21) + plane))

    @Test fun vkStarting() = assertEquals(State.PENDING, VideoPlane.parse(root + layer(vk, "0x00000002", none)))

    @Test fun soap4uDrawsItself() = assertEquals(
        State.NONE,
        VideoPlane.parse(
            root + layer("SurfaceView - com.soap4u.android/com.soap4u.android.MainActivity#0", "0x00000002", "1920x1080:1920,RGBA_8888"),
        ),
    )

    @Test fun secureVideoDoesNotFreeze() = assertEquals(
        State.SECURE,
        VideoPlane.parse(root + layer("SurfaceView - tv.example.drm/.PlayerActivity#0", "0x00000082", "3840x2160:3840,Unknown 0x000011") + plane),
    )

    // Apple TV: a secure surface for the video, an ordinary one over it for the menus and subtitles.
    private val atvVideo = "SurfaceView - com.apple.atve.androidtv.appletv/com.apple.atve.androidtv.appletv.MainActivity#0"
    private val atvUi = layer(
        "SurfaceView - com.apple.atve.androidtv.appletv/com.apple.atve.androidtv.appletv.MainActivity#1",
        "0x00000000", "1920x1080:1920,RGBA_8888",
    )

    @Test fun appleTvFilm() = assertEquals(
        State.SECURE,
        VideoPlane.parse(root + layer(atvVideo, "0x00000082", "1084x 542:1088,Unknown 0x000011") + atvUi + plane),
    )

    @Test fun appleTvBeforeTheFilmHoldsNothing() =
        assertEquals(State.NONE, VideoPlane.parse(root + layer(atvVideo, "0x00000082", none) + atvUi))

    @Test fun appleTvStoppedVideo() =
        assertEquals(State.NONE, VideoPlane.parse(root + layer(atvVideo, "0x00000082", "   1x   1:  16,RGBx_8888") + atvUi))

    @Test fun onlyOpenAndPendingHoldTheCapture() =
        assertEquals(listOf(State.PENDING, State.OPEN), State.entries.filter { it.freezes })

    @Test fun hiddenSurfaceIsIgnored() = assertEquals(State.NONE, VideoPlane.parse(root + layer(vk, "0x00000003", none)))

    @Test fun planeWithoutSurfaceDetailsStillCounts() = assertEquals(State.OPEN, VideoPlane.parse(root + plane))

    @Test fun nothing() = assertEquals(State.NONE, VideoPlane.parse(""))

    @Test fun backgroundAloneIsNotASurface() = assertEquals(State.NONE, VideoPlane.parse(root))
}
