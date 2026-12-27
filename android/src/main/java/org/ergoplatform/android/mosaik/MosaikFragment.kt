package org.ergoplatform.android.mosaik

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.*
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.widget.Toolbar
import androidx.compose.material.DropdownMenu
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PermContactCalendar
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.navigation.fragment.navArgs
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.zxing.integration.android.IntentIntegrator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ergoplatform.ApiServiceManager
import org.ergoplatform.android.AppDatabase
import org.ergoplatform.android.Preferences
import org.ergoplatform.android.R
import org.ergoplatform.android.addressbook.ChooseAddressDialogCallback
import org.ergoplatform.android.addressbook.ChooseAddressDialogFragment
import org.ergoplatform.android.databinding.FragmentMosaikBinding
import org.ergoplatform.android.ergoauth.ErgoAuthenticationFragment
import org.ergoplatform.android.persistence.AndroidCacheFiles
import org.ergoplatform.android.transactions.ErgoPaySigningFragment
import org.ergoplatform.android.ui.*
import org.ergoplatform.android.wallet.ChooseWalletListBottomSheetDialog
import org.ergoplatform.android.wallet.WalletChooserCallback
import org.ergoplatform.android.wallet.addresses.AddressChooserCallback
import org.ergoplatform.android.wallet.addresses.ChooseAddressListDialogFragment
import org.ergoplatform.compose.tokens.getAppMosaikTokenLabelBuilder
import org.ergoplatform.mosaik.LocalMosaikToolbarAddressId
import org.ergoplatform.mosaik.MosaikComposeConfig
import org.ergoplatform.mosaik.MosaikStyleConfig
import org.ergoplatform.mosaik.MosaikViewTree
import org.ergoplatform.mosaik.TreeElement
import org.ergoplatform.mosaik.model.MosaikContext
import org.ergoplatform.mosaik.model.ui.input.ErgAddressInputField
import org.ergoplatform.mosaik.model.ui.input.ErgoAddressChooseButton
import org.ergoplatform.persistance.IAddressWithLabel
import org.ergoplatform.persistance.WalletConfig

class MosaikFragment : Fragment(), WalletChooserCallback, AddressChooserCallback,
    ChooseAddressDialogCallback {
    private var _binding: FragmentMosaikBinding? = null
    private val binding get() = _binding!!

    private val viewModel: MosaikViewModel by viewModels()
    private val args by navArgs<MosaikFragmentArgs>()
    private var toolbarWalletName: Pair<String, String>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(true)

        parentFragmentManager.setFragmentResultListener(
            ErgoAuthenticationFragment.ergoAuthActionRequestKey,
            this
        ) { _, bundle ->
            if (bundle.getBoolean(
                    ErgoAuthenticationFragment.ergoAuthActionCompletedBundleKey,
                    false
                )
            ) {
                viewModel.ergoAuthActionCompleted()
            }
        }
        parentFragmentManager.setFragmentResultListener(
            ErgoPaySigningFragment.ergoPayActionRequestKey,
            this
        ) { _, bundle ->
            if (bundle.getBoolean(ErgoPaySigningFragment.ergoPayActionCompletedBundleKey, false)) {
                viewModel.ergoPayActionCompleted()
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentMosaikBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.fragmentTitle.text = args.title ?: args.url

        // Observe events and live data
        viewModel.browserEvent.observe(viewLifecycleOwner) { url ->
            url?.let { openUrlWithBrowser(requireContext(), url) }
        }
        viewModel.pasteToClipboardEvent.observe(viewLifecycleOwner) { text ->
            text?.let { copyStringToClipboard(text, requireContext(), binding.root) }
        }
        viewModel.showDialogEvent.observe(viewLifecycleOwner) { dialog ->
            hideForcedSoftKeyboard(requireContext(), binding.composeView)
            dialog?.let {
                val builder = MaterialAlertDialogBuilder(requireContext())
                    .setMessage(dialog.message)
                    .setPositiveButton(dialog.positiveButtonText) { _, _ ->
                        dialog.positiveButtonClicked?.invoke()
                    }

                dialog.negativeButtonText?.let {
                    builder.setNegativeButton(dialog.negativeButtonText) { _, _ ->
                        dialog.negativeButtonClicked?.invoke()
                    }
                }

                builder.show()

            }
        }
        viewModel.manifestLiveData.observe(viewLifecycleOwner) { manifest ->
            updateTitle(manifest?.appName)
            requireActivity().invalidateOptionsMenu()
            hideForcedSoftKeyboard(requireContext(), binding.composeView)

            backPressedHandler.isEnabled = viewModel.mosaikRuntime.canNavigateBack()
        }
        viewModel.noAppLiveData.observe(viewLifecycleOwner) { errorCause ->
            binding.layoutNoApp.visibility = if (errorCause == null) View.GONE else View.VISIBLE
            binding.composeView.visibility = if (errorCause == null) View.VISIBLE else View.GONE
            errorCause?.let {
                binding.textNoApp.text = viewModel.mosaikRuntime.getUserErrorMessage(errorCause)
            }
        }
        viewModel.showWalletChooserEvent.observe(viewLifecycleOwner) { valueId ->
            valueId?.let {
                ChooseWalletListBottomSheetDialog().show(childFragmentManager, null)
            }
        }
        viewModel.showAddressChooserEvent.observe(viewLifecycleOwner) { valueId ->
            valueId?.let {
                ChooseAddressListDialogFragment.newInstance(viewModel.mosaikRuntime.walletForAddressChooser!!.walletConfig.id)
                    .show(childFragmentManager, null)
            }
        }
        viewModel.ergoPayActionEvent.observe(viewLifecycleOwner) { ergoPayAction ->
            ergoPayAction?.let {
                findNavController().navigateSafe(
                    MosaikFragmentDirections.actionMosaikFragmentToErgoPaySigningFragment(
                        ergoPayAction.url
                    )
                )
            }
        }
        viewModel.ergoAuthActionEvent.observe(viewLifecycleOwner) { ergoAuthAction ->
            ergoAuthAction?.let {
                findNavController().navigateSafe(
                    MosaikFragmentDirections.actionMosaikFragmentToErgoAuthenticationFragment(
                        ergoAuthAction.url
                    )
                )
            }
        }
        viewModel.scanQrCodeEvent.observe(viewLifecycleOwner) { qrScanActionId ->
            qrScanActionId?.let {
                QrScannerActivity.startFromFragment(this)
            }
        }
        viewModel.showTokenInfoEvent.observe(viewLifecycleOwner) { tokenId ->
            tokenId?.let {
                findNavController().navigateSafe(
                    MosaikFragmentDirections.actionMosaikFragmentToTokenInformationDialogFragment(
                        tokenId
                    )
                )
            }
        }

        // click listeners
        binding.buttonNoApp.setOnClickListener {
            viewModel.retryLoading()
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.mosaikRuntime.viewTree.uiLockedState.collect { locked ->
                if (locked && _binding != null)
                    hideForcedSoftKeyboard(requireContext(), binding.composeView)
            }
        }

        val viewTree = viewModel.mosaikRuntime.viewTree
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewTree.contentState.combine(viewTree.valueState) { (_, root), _ ->
                    toolbarWallet(root)?.let { node ->
                        Triple(node.id, (node.element as ErgoAddressChooseButton).isEnabled, selectedAddress(node))
                    }
                }.distinctUntilChanged().collectLatest { selection ->
                    toolbarWalletName = null
                    updateTitle(viewModel.manifestLiveData.value?.appName)
                    activity?.invalidateOptionsMenu()
                    val address = selection?.third
                    if (address != null) {
                        val provider = AppDatabase.getInstance(requireContext()).walletDbProvider
                        val name = withContext(Dispatchers.IO) {
                            val walletAddress = provider.loadWalletAddress(address)
                            provider.loadWalletByFirstAddress(walletAddress?.walletFirstAddress ?: address)
                                ?.displayName?.trim()?.takeIf { it.isNotEmpty() }
                        }
                        if (name != null) {
                            toolbarWalletName = address to name
                            activity?.invalidateOptionsMenu()
                        }
                    }
                }
            }
        }

        // set up Compose view
        MosaikComposeConfig.apply {
            val dpToPx = binding.root.resources.displayMetrics.density
            scrollMinAlpha = 0f
            convertByteArrayToImageBitmap = { byteArray, pixelSize ->
                decodeSampledBitmapFromByteArray(
                    byteArray,
                    pixelSize,
                    pixelSize
                ).asImageBitmap()
            }
            qrCodeSize = 250.dp
            val qrSizePx = (250 * dpToPx).toInt()
            convertQrCodeContentToImageBitmap =
                { convertQrCodeToBitmap(it, qrSizePx, qrSizePx)?.asImageBitmap() }
            preselectEditableInputs = false

            DropDownMenu = { expanded,
                             dismiss,
                             modifier,
                             content ->
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = dismiss,
                    modifier = modifier,
                    content = content,
                )
            }

            DropDownItem = { onClick, content ->
                DropdownMenuItem(onClick = onClick, content = content)
            }

            // Mosaik 3: dropdown lists with search, images or details open a list to choose from
            ChooserDialog = { dismiss, content ->
                Dialog(onDismissRequest = dismiss) {
                    Surface(
                        shape = RoundedCornerShape(MosaikStyleConfig.cardShapeRadius),
                        color = MaterialTheme.colors.surface
                    ) {
                        content()
                    }
                }
            }

            TokenLabel = getAppMosaikTokenLabelBuilder(
                tokenDb = { AppDatabase.getInstance(requireContext()).tokenDbProvider },
                apiService = { ApiServiceManager.getOrInit(Preferences(requireContext())) },
                stringResolver = { AndroidStringProvider(requireContext()) }
            )

            getTextFieldTrailingIcon = { element ->
                if (element is ErgAddressInputField && element.isEnabled && !element.isReadOnly) {
                    Pair(Icons.Default.PermContactCalendar) {
                        viewModel.chooseAddressFromAddressbookId = element.id
                        ChooseAddressDialogFragment().show(childFragmentManager, null)
                    }
                } else
                    null
            }
        }
        binding.composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        binding.composeView.setContent {
            AppComposeTheme {
                val root = viewTree.contentState.collectAsState().value.second
                CompositionLocalProvider(LocalMosaikToolbarAddressId provides toolbarWallet(root)?.id) {
                    MosaikViewTree(viewTree)
                }
            }
        }

        // initialize our view
        requireActivity().onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            backPressedHandler
        )

        val context = requireContext()
        viewModel.initialize(
            args.url,
            AppDatabase.getInstance(context),
            getPlatformType(),
            AndroidStringProvider(context),
            Preferences(context),
            AndroidCacheFiles(context)
        )
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.fragment_mosaik_app, menu)
        val connect = menu.findItem(R.id.menu_mosaik_connect)
        connect.actionView?.setOnClickListener { onOptionsItemSelected(connect) }
    }

    override fun onPrepareOptionsMenu(menu: Menu) {
        super.onPrepareOptionsMenu(menu)
        val chooser = toolbarWallet(viewModel.mosaikRuntime.viewTree.content)
        val button = chooser?.element as? ErgoAddressChooseButton
        val address = selectedAddress(chooser)
        val walletName = toolbarWalletName?.takeIf { it.first == address }?.second
        val connectTitle = walletName ?: address?.let { it.take(4) + "…" + it.takeLast(4) }
            ?: getString(R.string.mosaik_connect_wallet)
        menu.findItem(R.id.menu_mosaik_connect).apply {
            isVisible = button != null
            isEnabled = button?.isEnabled == true
            title = connectTitle
            (actionView as? TextView)?.apply {
                text = connectTitle
                isEnabled = button?.isEnabled == true
                contentDescription = connectTitle
                tooltipText = connectTitle
            }
        }
        menu.findItem(R.id.menu_mosaik_disconnect).apply {
            isVisible = address != null && button?.isMandatory == false
            isEnabled = button?.isEnabled == true
        }
        menu.findItem(R.id.menu_switch_favorite).apply {
            setIcon(
                if (viewModel.mosaikRuntime.isFavoriteApp) R.drawable.ic_favorite_24
                else R.drawable.ic_favorite_no_24
            )
            isEnabled = viewModel.mosaikRuntime.canSwitchFavorite()
        }
        menu.findItem(R.id.menu_delete_data).isEnabled = viewModel.mosaikRuntime.appUrl != null
    }

    override fun onResume() {
        super.onResume()
        updateTitle(viewModel.manifestLiveData.value?.appName)
        viewModel.mosaikRuntime.checkViewTreeValidity()
    }

    override fun onPause() {
        activity?.findViewById<Toolbar>(R.id.toolbar)?.setTitleTextColor(Color.TRANSPARENT)
        super.onPause()
    }

    private fun updateTitle(appName: String?) {
        val title = appName ?: args.title ?: args.url
        val usesToolbar = toolbarWallet(viewModel.mosaikRuntime.viewTree.content) != null
        binding.fragmentTitle.text = title
        binding.fragmentTitle.visibility = if (usesToolbar) View.GONE else View.VISIBLE
        if (isResumed) {
            activity?.findViewById<Toolbar>(R.id.toolbar)?.apply {
                if (usesToolbar) this.title = title
                setTitleTextColor(
                    if (usesToolbar) ContextCompat.getColor(requireContext(), R.color.text_color)
                    else Color.TRANSPARENT
                )
            }
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.menu_mosaik_connect || item.itemId == R.id.menu_mosaik_disconnect) {
            val runtime = viewModel.mosaikRuntime
            val chooser = toolbarWallet(runtime.viewTree.content)
            val button = chooser?.element as? ErgoAddressChooseButton
            if (chooser != null && button?.isEnabled == true && !runtime.viewTree.uiLocked) {
                if (item.itemId == R.id.menu_mosaik_connect) chooser.clicked()
                else if (!button.isMandatory && selectedAddress(chooser) != null) {
                    chooser.id?.let { runtime.setValue(it, null) }
                }
            }
            return true
        } else if (item.itemId == R.id.menu_switch_favorite) {
            viewModel.mosaikRuntime.switchFavorite()
            return true
        } else if (item.itemId == R.id.menu_delete_data) {
            viewModel.mosaikRuntime.resetAppData()
            return true
        }

        return super.onOptionsItemSelected(item)
    }

    private fun toolbarWallet(root: TreeElement?): TreeElement? {
        var result: TreeElement? = null
        root?.visitAllElements { node ->
            val chooser = node.element as? ErgoAddressChooseButton
            if (result == null && node.id != null &&
                chooser?.isShowInToolbar == true && chooser.isVisible
            ) result = node
        }
        return result
    }

    private fun selectedAddress(node: TreeElement?): String? =
        (node?.currentValue as? String)?.takeIf { it.isNotBlank() }

    override fun onWalletChosen(walletConfig: WalletConfig) {
        // ok, let's see if we have multiple addresses
        viewLifecycleOwner.lifecycleScope.launch {
            val wallet = withContext(Dispatchers.IO) {
                AppDatabase.getInstance(requireContext())
                    .walletDbProvider.loadWalletWithStateById(walletConfig.id)
            }
            viewModel.mosaikRuntime.onWalletChosen(wallet!!)
        }
    }

    override fun onAddressChosen(addressDerivationIdx: Int?) {
        // from wallet address chooser
        viewModel.mosaikRuntime.onAddressChosen(addressDerivationIdx!!)
    }

    override fun onAddressChosen(address: IAddressWithLabel) {
        // from wallet and address book chooser
        viewModel.chooseAddressFromAddressbookId?.let { id ->
            viewModel.mosaikRuntime.setValue(id, address.address, updateInView = true)
        }
    }

    private fun getPlatformType(): MosaikContext.Platform {
        // Chrome OS
        return if (requireContext().packageManager.hasSystemFeature("org.chromium.arc.device_management"))
            MosaikContext.Platform.DESKTOP
        else if (resources.getBoolean(R.bool.isTablet))
            MosaikContext.Platform.TABLET
        else
            MosaikContext.Platform.PHONE
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
        MosaikComposeConfig.apply {
            // TokenLabel references this fragment (requireContext Call), so we set it as a DisposableEffect that is cleaned up
            TokenLabel = { properties, modifier, content -> }
            // references this fragment (viewModel, fragment manager)
            getTextFieldTrailingIcon = { null }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (result != null) {
            result.contents?.let { viewModel.qrCodeScanned(it) }
        } else {
            super.onActivityResult(requestCode, resultCode, data)
        }
    }

    private val backPressedHandler = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            viewModel.mosaikRuntime.navigateBack()
            isEnabled = viewModel.mosaikRuntime.canNavigateBack()
        }

    }
}
