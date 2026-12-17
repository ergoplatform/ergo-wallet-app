package org.ergoplatform.ios.ui

import org.robovm.apple.avfoundation.AVLayerVideoGravity
import org.robovm.apple.avfoundation.AVPlayerItem
import org.robovm.apple.avfoundation.AVPlayerLayer
import org.robovm.apple.avfoundation.AVPlayerLooper
import org.robovm.apple.avfoundation.AVQueuePlayer
import org.robovm.apple.coregraphics.CGRect
import org.robovm.apple.foundation.NSBundle
import org.robovm.apple.uikit.UIColor
import org.robovm.apple.uikit.UIImageView
import org.robovm.apple.uikit.UITraitCollection
import org.robovm.apple.uikit.UIUserInterfaceStyle
import org.robovm.apple.uikit.UIView
import org.robovm.apple.uikit.UIViewContentMode

/**
 * Animated Ergo logo: plays resources/video/ergo_logo_light.mp4 or ergo_logo_dark.mp4 in a loop,
 * depending on the current appearance. The static logo is shown while no video is playing and
 * when the video can't be loaded. Call [start] when the view gets visible, [stop] when it is not.
 */
class LogoVideoView(private val size: Double) : UIView(CGRect.Zero()) {
    private val staticLogo = UIImageView(ergoLogoImage.imageWithTintColor(UIColor.label())).apply {
        contentMode = UIViewContentMode.ScaleAspectFit
    }
    private var player: AVQueuePlayer? = null
    private var looper: AVPlayerLooper? = null
    private var playerLayer: AVPlayerLayer? = null
    private var playingDarkVideo = false

    init {
        fixedHeight(size)
        addSubview(staticLogo)
        staticLogo.leftToSuperview(inset = size * 0.15).centerVertical()
            .fixedWidth(size * 0.7).fixedHeight(size * 0.7)
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        playerLayer?.frame = CGRect(0.0, 0.0, size, size)
    }

    // The appearance is only reliable once the view is in a window: before that, a view reports
    // the light appearance even when the app is shown dark
    override fun didMoveToWindow() {
        super.didMoveToWindow()
        if (window != null) start()
    }

    override fun traitCollectionDidChange(previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        // switches between the light and the dark clip
        if (window != null && player != null) start()
    }

    fun start() {
        val currentWindow = window ?: return
        val dark = currentWindow.traitCollection.userInterfaceStyle == UIUserInterfaceStyle.Dark
        if (player != null && dark == playingDarkVideo) {
            player?.play()
            return
        }

        stop()
        try {
            val videoUrl = NSBundle.getMainBundle().findResourceURL(
                if (dark) "ergo_logo_dark" else "ergo_logo_light", "mp4", "video"
            ) ?: return

            val newPlayer = AVQueuePlayer()
            newPlayer.setMuted(true)
            looper = AVPlayerLooper(newPlayer, AVPlayerItem(videoUrl))
            val newLayer = AVPlayerLayer(newPlayer)
            newLayer.videoGravity = AVLayerVideoGravity.ResizeAspect
            newLayer.frame = CGRect(0.0, 0.0, size, size)
            layer.addSublayer(newLayer)

            player = newPlayer
            playerLayer = newLayer
            playingDarkVideo = dark
            staticLogo.isHidden = true
            newPlayer.play()
        } catch (t: Throwable) {
            // the static logo stays
            stop()
        }
    }

    fun stop() {
        try {
            player?.pause()
            playerLayer?.removeFromSuperlayer()
        } catch (t: Throwable) {
            // nothing to do
        }
        looper = null
        player = null
        playerLayer = null
        staticLogo.isHidden = false
    }
}
