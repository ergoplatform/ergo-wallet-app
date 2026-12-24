package org.ergoplatform.android.tokens

import android.media.MediaPlayer
import android.net.Uri
import org.ergoplatform.android.R
import org.ergoplatform.persistance.THUMBNAIL_TYPE_NFT_AUDIO
import org.ergoplatform.persistance.THUMBNAIL_TYPE_NFT_VID
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.viewModels
import androidx.navigation.fragment.navArgs
import androidx.transition.TransitionManager
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import org.ergoplatform.android.Preferences
import org.ergoplatform.android.databinding.FragmentTokenInformationBinding
import org.ergoplatform.android.ui.AndroidStringProvider
import org.ergoplatform.android.ui.copyStringToClipboard
import org.ergoplatform.android.ui.openUrlWithBrowser
import org.ergoplatform.getExplorerTokenUrl
import org.ergoplatform.getExplorerTxUrl
import org.ergoplatform.tokens.getHttpContentLink

class TokenInformationDialogFragment : BottomSheetDialogFragment() {
    private var _binding: FragmentTokenInformationBinding? = null
    private val binding get() = _binding!!

    private val args: TokenInformationDialogFragmentArgs by navArgs()

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {

        _binding = FragmentTokenInformationBinding.inflate(inflater, container, false)
        return binding.root

    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.buttonDone.setOnClickListener { buttonDone() }

        val viewModel: TokenInformationViewModel by viewModels()

        viewModel.init(args.tokenId, requireContext())

        viewModel.tokenInfo.observe(viewLifecycleOwner) { token ->
            binding.progressCircular.visibility = View.GONE
            token?.apply {
                binding.mainLayout.visibility = View.VISIBLE
                updateLayout(viewModel)
                setupMediaPlayback(viewModel)
                binding.labelMintingTxId.setOnClickListener {
                    openUrlWithBrowser(requireContext(), getExplorerTxUrl(mintingTxId))
                }
            } ?: run { binding.tvError.visibility = View.VISIBLE }
        }

        viewModel.downloadState.observe(viewLifecycleOwner) {
            updateLayout(viewModel, true)
        }

        binding.labelTokenId.setOnClickListener {
            openUrlWithBrowser(
                requireContext(),
                getExplorerTokenUrl(binding.labelTokenId.text.toString())
            )
        }
        binding.labelTokenDescription.setOnClickListener {
            // XML animateLayoutChanges does not work in BottomSheet
            TransitionManager.beginDelayedTransition(binding.mainLayout)
            binding.labelTokenDescription.maxLines =
                if (binding.labelTokenDescription.maxLines == 5) 1000 else 5
        }
        binding.buttonDownloadContent.setOnClickListener {
            viewModel.uiLogic.downloadContent(
                Preferences(requireContext())
            )
        }
        binding.labelContentLink.setOnClickListener {
            viewModel.uiLogic.eip4Token?.nftContentLink?.let { contentLink ->
                val context = requireContext()
                val success = openUrlWithBrowser(context, contentLink)

                if (!success) {
                    viewModel.uiLogic.eip4Token!!.getHttpContentLink(Preferences(requireContext()))
                        ?.let { openUrlWithBrowser(context, it) }
                }
            }
        }
        binding.labelContentHash.setOnClickListener {
            copyStringToClipboard(binding.labelContentHash.text.toString(), requireContext(), null)
        }
    }

    private fun updateLayout(
        viewModel: TokenInformationViewModel,
        onlyPreview: Boolean = false
    ) {
        val context = requireContext()
        val tokenInformationLayoutView = TokenInformationLayoutView(binding)
        if (onlyPreview) {
            tokenInformationLayoutView.updateNftPreview(viewModel.uiLogic)
        } else {
            tokenInformationLayoutView.updateLayout(
                viewModel.uiLogic,
                AndroidStringProvider(context),
                args.amount
            )
        }
    }

    private fun buttonDone() {
        dismiss()
    }

    private var audioPlayer: MediaPlayer? = null
    private var mediaStarted = false

    /**
     * Audio and video NFTs get a play button. The content is streamed from the IPFS gateway when
     * the user starts it.
     */
    private fun setupMediaPlayback(viewModel: TokenInformationViewModel) {
        val thumbnailType = viewModel.uiLogic.tokenInformation?.thumbnailType
        val isVideo = thumbnailType == THUMBNAIL_TYPE_NFT_VID
        val isAudio = thumbnailType == THUMBNAIL_TYPE_NFT_AUDIO
        val contentLink = try {
            viewModel.uiLogic.eip4Token?.getHttpContentLink(Preferences(requireContext()))
        } catch (t: Throwable) {
            null
        }

        if ((!isVideo && !isAudio) || contentLink == null) {
            binding.layoutMedia.visibility = View.GONE
            return
        }
        binding.layoutMedia.visibility = View.VISIBLE
        // the icon for the kind of NFT is not needed next to the play button
        binding.layoutThumbnail.visibility = View.GONE

        binding.buttonPlayMedia.setOnClickListener {
            try {
                if (isVideo) toggleVideo(contentLink) else toggleAudio(contentLink)
            } catch (t: Throwable) {
                onMediaStopped(true)
            }
        }
    }

    private fun toggleVideo(contentLink: String) {
        val videoView = binding.videoNft
        if (!mediaStarted) {
            mediaStarted = true
            videoView.visibility = View.VISIBLE
            binding.mediaProgress.visibility = View.VISIBLE
            videoView.setOnPreparedListener {
                _binding?.mediaProgress?.visibility = View.GONE
                videoView.start()
                showMediaPlaying(true)
            }
            videoView.setOnCompletionListener { showMediaPlaying(false) }
            videoView.setOnErrorListener { _, _, _ ->
                onMediaStopped(true)
                true
            }
            videoView.setVideoURI(Uri.parse(contentLink))
        } else if (videoView.isPlaying) {
            videoView.pause()
            showMediaPlaying(false)
        } else {
            videoView.start()
            showMediaPlaying(true)
        }
    }

    private fun toggleAudio(contentLink: String) {
        val player = audioPlayer
        if (!mediaStarted || player == null) {
            mediaStarted = true
            binding.mediaProgress.visibility = View.VISIBLE
            audioPlayer = MediaPlayer().apply {
                setDataSource(contentLink)
                setOnPreparedListener {
                    _binding?.mediaProgress?.visibility = View.GONE
                    it.start()
                    showMediaPlaying(true)
                }
                setOnCompletionListener { showMediaPlaying(false) }
                setOnErrorListener { _, _, _ ->
                    onMediaStopped(true)
                    true
                }
                prepareAsync()
            }
        } else if (player.isPlaying) {
            player.pause()
            showMediaPlaying(false)
        } else {
            player.start()
            showMediaPlaying(true)
        }
    }

    private fun showMediaPlaying(playing: Boolean) {
        _binding?.buttonPlayMedia?.setImageResource(
            if (playing) R.drawable.ic_pause_24 else R.drawable.ic_play_24
        )
    }

    /**
     * Releases the players. After an error the user can start again with the play button.
     */
    private fun onMediaStopped(error: Boolean) {
        try {
            audioPlayer?.release()
        } catch (t: Throwable) {
            // nothing to do
        }
        audioPlayer = null
        mediaStarted = false
        _binding?.let {
            try {
                it.videoNft.stopPlayback()
            } catch (t: Throwable) {
                // nothing to do
            }
            it.mediaProgress.visibility = View.GONE
            if (error) it.videoNft.visibility = View.GONE
        }
        showMediaPlaying(false)
    }

    override fun onDestroyView() {
        onMediaStopped(false)
        super.onDestroyView()
        _binding = null
    }
}