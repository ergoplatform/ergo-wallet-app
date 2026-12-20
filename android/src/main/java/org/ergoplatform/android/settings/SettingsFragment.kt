package org.ergoplatform.android.settings

import android.Manifest.permission.POST_NOTIFICATIONS
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import androidx.navigation.navGraphViewModels
import org.ergoplatform.WalletStateSyncManager
import org.ergoplatform.api.TOKEN_VERIFICATION_ENABLED
import org.ergoplatform.android.*
import org.ergoplatform.android.databinding.FragmentSettingsBinding
import org.ergoplatform.android.ui.AndroidStringProvider
import org.ergoplatform.android.ui.enableLinks
import org.ergoplatform.android.ui.navigateSafe
import org.ergoplatform.android.ui.showDialogWithCopyOption

class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null

    // This property is only valid between onCreateView and onDestroyView.
    private val binding get() = _binding!!

    private val viewModel: SettingsViewModel by navGraphViewModels(R.id.navigation_settings)

    private val requestPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted: Boolean ->
            // we can react on user's choice
            println(isGranted)
        }

    @SuppressLint("SetTextI18n")
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)

        binding.labelVersion.text = BuildConfig.VERSION_NAME
        binding.labelBuildBy.text = getString(R.string.desc_about, getString(R.string.about_year))

        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupLogoVideo()

        binding.switchErgPriceOnChain.isChecked = Preferences(requireContext()).ergPriceOnChain
        binding.switchErgPriceOnChain.setOnCheckedChangeListener { _, isChecked ->
            Preferences(requireContext()).ergPriceOnChain = isChecked
            // the price is read from the new source with the next refresh
            WalletStateSyncManager.getInstance().invalidateCache()
        }
        binding.switchTokenPricesMobileData.isChecked =
            Preferences(requireContext()).tokenPricesOnMobileData
        binding.switchTokenPricesMobileData.setOnCheckedChangeListener { _, isChecked ->
            Preferences(requireContext()).tokenPricesOnMobileData = isChecked
        }

        binding.switchBalanceHero.isChecked = Preferences(requireContext()).showBalanceHero
        binding.switchBalanceHero.setOnCheckedChangeListener { _, isChecked ->
            Preferences(requireContext()).showBalanceHero = isChecked
        }

        // makes the links clickable
        binding.labelMoreInfo.enableLinks()
        binding.labelCoingecko.enableLinks()
        if (TOKEN_VERIFICATION_ENABLED) binding.labelTokenVerification.enableLinks()
        else binding.labelTokenVerification.setText(R.string.desc_token_verification_off)

        showDisplayCurrency()

        binding.displayCurrency.setOnClickListener {
            DisplayCurrencyListDialogFragment().show(childFragmentManager, null)
        }

        setBalanceNotifButtonTitle()
        binding.balanceNotification.setOnClickListener {
            val context = requireContext()
            val prefs = Preferences(context)
            viewModel.uiLogic.changeBalanceSyncInterval(prefs)
            BackgroundSync.rescheduleJob(context)
            setBalanceNotifButtonTitle()

            if (prefs.balanceSyncInterval != 0L &&
                ContextCompat.checkSelfPermission(
                    context,
                    POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissionLauncher.launch(POST_NOTIFICATIONS)
            }
        }

        setDayNightModeButtonColor(AppCompatDelegate.getDefaultNightMode())
        binding.darkModeSystem.setOnClickListener { changeDayNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM) }
        binding.darkModeDay.setOnClickListener { changeDayNightMode(AppCompatDelegate.MODE_NIGHT_NO) }
        binding.darkModeNight.setOnClickListener { changeDayNightMode(AppCompatDelegate.MODE_NIGHT_YES) }

        binding.buttonConnectionSettings.setOnClickListener {
            findNavController().navigateSafe(SettingsFragmentDirections.actionNavigationSettingsToConnectionSettingsDialogFragment())
        }

        binding.containerDebugInformation.visibility =
            if (App.lastStackTrace.isNullOrBlank()) View.GONE else View.VISIBLE

        binding.buttonDebugInformation.setOnClickListener {
            App.lastStackTrace?.let {
                showDialogWithCopyOption(requireContext(), it)
            }
        }

        setButtonDownloadContentText()
        binding.buttonDownloadContent.setOnClickListener {
            val preferences = Preferences(requireContext())
            preferences.downloadNftContent = !preferences.downloadNftContent
            setButtonDownloadContentText()
        }

        setAppLockButtonText()
        binding.buttonAppLock.setOnClickListener {
            val preferences = Preferences(requireContext())
            (activity as? MainActivity)?.showBiometricPrompt {
                preferences.enableAppLock = !preferences.enableAppLock
                setAppLockButtonText()
            }
        }
    }

    private fun setButtonDownloadContentText() {
        binding.buttonDownloadContent.setText(
            if (Preferences(requireContext()).downloadNftContent) R.string.button_download_content_off
            else R.string.button_download_content_on
        )
    }

    private fun setAppLockButtonText() {
        binding.buttonAppLock.setText(
            if (Preferences(requireContext()).enableAppLock) R.string.button_download_content_off
            else R.string.button_download_content_on
        )
    }

    private fun setBalanceNotifButtonTitle() {
        val context = requireContext()
        binding.balanceNotification.text = viewModel.uiLogic.getBalanceSyncButtonText(
            Preferences(context),
            AndroidStringProvider(context)
        )
    }

    private fun changeDayNightMode(mode: Int) {
        Preferences(requireContext()).dayNightMode = mode
        setDayNightModeButtonColor(mode)
    }

    private fun setDayNightModeButtonColor(mode: Int) {
        listOf(
            binding.darkModeSystem to AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            binding.darkModeDay to AppCompatDelegate.MODE_NIGHT_NO,
            binding.darkModeNight to AppCompatDelegate.MODE_NIGHT_YES,
        ).forEach { (button, buttonMode) ->
            val chosen = mode == buttonMode
            button.backgroundTintList = ResourcesCompat.getColorStateList(
                resources, if (chosen) R.color.primary else R.color.secondary, null
            )
            // the text has to contrast with the background: dark on orange,
            // and the opposite of the text color on the other buttons
            button.setTextColor(
                ResourcesCompat.getColorStateList(
                    resources,
                    if (chosen) R.color.text_color_onbrand else R.color.text_color_ondark,
                    null
                )
            )
        }
    }

    fun showDisplayCurrency() {
        binding.displayCurrency.text = viewModel.uiLogic.getFiatCurrencyButtonText(
            Preferences(requireContext()), AndroidStringProvider(requireContext())
        )
    }

    private var logoPlayer: MediaPlayer? = null

    /**
     * Plays the animated logo (res/raw/ergo_logo.mp4, dark variant in raw-night) in a loop.
     * The static logo stays visible until the first video frame is shown and when playing fails.
     */
    private fun setupLogoVideo() {
        binding.logoVideo.isOpaque = false
        binding.logoVideo.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                startLogoVideo(Surface(surfaceTexture))
            }

            override fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
            }

            override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                stopLogoVideo()
                return true
            }

            override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) {
            }
        }
    }

    private fun startLogoVideo(surface: Surface) {
        stopLogoVideo()
        try {
            val videoFile = resources.openRawResourceFd(R.raw.ergo_logo)
            logoPlayer = MediaPlayer().apply {
                setDataSource(videoFile.fileDescriptor, videoFile.startOffset, videoFile.length)
                videoFile.close()
                setSurface(surface)
                isLooping = true
                setVolume(0f, 0f)
                setOnInfoListener { _, what, _ ->
                    if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                        _binding?.ergoLogo?.visibility = View.INVISIBLE
                    }
                    false
                }
                setOnPreparedListener { it.start() }
                prepareAsync()
            }
        } catch (t: Throwable) {
            // the static logo stays
            stopLogoVideo()
        }
    }

    private fun stopLogoVideo() {
        try {
            logoPlayer?.release()
        } catch (t: Throwable) {
            // nothing to do
        }
        logoPlayer = null
        _binding?.ergoLogo?.visibility = View.VISIBLE
    }

    override fun onDestroyView() {
        stopLogoVideo()
        super.onDestroyView()
        _binding = null
    }
}