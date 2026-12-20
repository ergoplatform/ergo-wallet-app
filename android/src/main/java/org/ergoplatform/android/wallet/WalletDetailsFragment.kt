package org.ergoplatform.android.wallet

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.widget.TextView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ergoplatform.android.persistence.AndroidCacheFiles
import org.ergoplatform.tokens.NftContentCache
import android.R.attr.button
import android.animation.LayoutTransition
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.*
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.Space
import android.widget.Toast
import androidx.core.view.forEach
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.navigation.fragment.navArgs
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.zxing.integration.android.IntentIntegrator
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import org.ergoplatform.ApiServiceManager
import org.ergoplatform.WalletStateSyncManager
import org.ergoplatform.android.AppDatabase
import org.ergoplatform.android.BackgroundSync
import org.ergoplatform.android.Preferences
import org.ergoplatform.android.R
import org.ergoplatform.android.databinding.EntryWalletNftBinding
import org.ergoplatform.android.databinding.EntryWalletTokenDetailsBinding
import org.ergoplatform.android.databinding.FragmentWalletDetailsBinding
import org.ergoplatform.android.tokens.WalletDetailsTokenEntryView
import org.ergoplatform.android.tokens.getThumbnailDrawableId
import org.ergoplatform.android.tokens.setTokenPrice
import org.ergoplatform.android.tokens.showTokenFilterPopup
import org.ergoplatform.android.transactions.inflateAddressTransactionEntry
import org.ergoplatform.android.ui.AndroidStringProvider
import org.ergoplatform.android.ui.QrScannerActivity
import org.ergoplatform.android.ui.decodeSampledBitmapFromByteArray
import org.ergoplatform.android.ui.navigateSafe
import org.ergoplatform.android.ui.postDelayed
import org.ergoplatform.android.wallet.addresses.AddressChooserCallback
import org.ergoplatform.android.wallet.addresses.ChooseAddressListDialogFragment
import org.ergoplatform.persistance.*
import org.ergoplatform.tokens.getTokenErgoValueSum
import org.ergoplatform.transactions.TransactionListManager
import org.ergoplatform.uilogic.transactions.AddressTransactionWithTokens


private const val NFT_GRID_COLUMNS = 3

// rows of the token list shown before "Show all tokens"
private const val TOKEN_LIST_LIMIT = 40

class WalletDetailsFragment : Fragment(), AddressChooserCallback {

    private val walletDetailsViewModel: WalletDetailsViewModel by viewModels()

    private var _binding: FragmentWalletDetailsBinding? = null
    private val binding get() = _binding!!

    private val args: WalletDetailsFragmentArgs by navArgs()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(true)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        walletDetailsViewModel.init(requireContext(), args.walletId)
        _binding = FragmentWalletDetailsBinding.inflate(layoutInflater, container, false)

        walletDetailsViewModel.address.observe(viewLifecycleOwner) { onDataChanged() }
        walletDetailsViewModel.tokenInfo.observe(viewLifecycleOwner) { onTokenInfoChanged(it) }
        currentlyShownTransactionList = null

        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val nodeConnector = WalletStateSyncManager.getInstance()
        binding.swipeRefreshLayout.setOnRefreshListener {
            val context = requireContext()
            if (!walletDetailsViewModel.uiLogic.refreshByUser(
                    Preferences(context),
                    AppDatabase.getInstance(context),
                    AndroidStringProvider(context),
                    rescheduleRefreshJob = { BackgroundSync.rescheduleJob(context) }
                )
            ) {
                binding.swipeRefreshLayout.isRefreshing = false
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            // an NFT picture was downloaded on the token screen: show it on its tile
            NftContentCache.lastCachedTokenId.collect { tokenId ->
                if (tokenId != null) {
                    nftTileImages[tokenId]?.let { loadNftTilePicture(tokenId, null, it) }
                    // it has a picture now and leaves the group of NFTs without one
                    if (nftTokenIdsWithoutPicture.contains(tokenId)) scheduleTokenListRebuild()
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    nodeConnector.isRefreshing.collect {
                        updateRefreshState()
                    }
                }
                launch {
                    TransactionListManager.isDownloading.collect { isDownloading ->
                        updateRefreshState()
                        if (!isDownloading) {
                            refreshShownTransactions()
                        }
                    }
                }
            }
        }

        // Set button listeners
        binding.cardTransactions.setOnClickListener {
            walletDetailsViewModel.wallet?.walletConfig?.id?.let { walletId ->
                findNavController().navigateSafe(
                    WalletDetailsFragmentDirections.actionNavigationWalletDetailsToAddressTransactionsFragment(
                        walletId, walletDetailsViewModel.selectedIdx ?: 0
                    )
                )
            }
        }

        binding.buttonConfigAddresses.setOnClickListener {
            findNavController().navigateSafe(
                WalletDetailsFragmentDirections.actionNavigationWalletDetailsToWalletAddressesFragment(
                    walletDetailsViewModel.wallet!!.walletConfig.id
                )
            )
        }

        binding.buttonReceive.setOnClickListener {
            findNavController().navigateSafe(
                WalletDetailsFragmentDirections.actionNavigationWalletDetailsToReceiveToWalletFragment(
                    walletDetailsViewModel.wallet!!.walletConfig.id,
                    walletDetailsViewModel.selectedIdx ?: 0
                )
            )
        }

        binding.buttonSend.setOnClickListener {
            findNavController().navigateSafe(
                WalletDetailsFragmentDirections.actionNavigationWalletDetailsToSendFundsFragment(
                    walletDetailsViewModel.wallet!!.walletConfig.id,
                    walletDetailsViewModel.selectedIdx ?: -1
                )
            )
        }

        binding.layoutAddressLabels.setOnClickListener {
            ChooseAddressListDialogFragment.newInstance(
                walletDetailsViewModel.wallet!!.walletConfig.id,
                true
            ).show(childFragmentManager, null)
        }

        binding.buttonScan.setOnClickListener {
            QrScannerActivity.startFromFragment(this)
        }

        binding.filterTokens.setOnClickListener {
            showTokenFilterPopup(walletDetailsViewModel.uiLogic, requireContext(), it)
        }

        // enable layout change animations after a short wait time
        postDelayed(500) { enableLayoutChangeAnimations() }
    }

    private fun updateRefreshState() {
        val isRefreshing =
            WalletStateSyncManager.getInstance().isRefreshing.value || TransactionListManager.isDownloading.value
        if (!isRefreshing) {
            binding.progressBar.hide()
            binding.swipeRefreshLayout.isRefreshing = false
        } else {
            binding.progressBar.show()
        }
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.fragment_wallet_details, menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.menu_settings) {
            findNavController().navigateSafe(
                WalletDetailsFragmentDirections.actionNavigationWalletDetailsToWalletConfigFragment(
                    walletDetailsViewModel.wallet!!.walletConfig.id
                )
            )

            return true
        } else
            return super.onOptionsItemSelected(item)
    }

    override fun onAddressChosen(addressDerivationIdx: Int?) {
        val context = requireContext()
        walletDetailsViewModel.uiLogic.newAddressIdxChosen(
            addressDerivationIdx,
            Preferences(context),
            AppDatabase.getInstance(context)
        )
    }

    private fun onDataChanged() {
        // The selected address changed. It is null for "all addresses"

        if (walletDetailsViewModel.wallet == null) {
            // wallet was deleted from config screen
            findNavController().popBackStack()
            return
        }

        // wallet is safely non-null here
        val wallet = walletDetailsViewModel.wallet!!

        binding.walletName.text = wallet.walletConfig.displayName

        // fill address or label
        binding.addressLabel.text =
            walletDetailsViewModel.uiLogic.getAddressLabel(AndroidStringProvider(requireContext()))

        // fill balances
        val ergoAmount = walletDetailsViewModel.uiLogic.getErgoBalance()
        val unconfirmed = walletDetailsViewModel.uiLogic.getUnconfirmedErgoBalance()

        binding.walletBalance.setAmount(ergoAmount.toBigDecimal())
        binding.walletUnconfirmed.setAmount(unconfirmed.toBigDecimal())
        binding.walletUnconfirmed.visibility = if (unconfirmed.isZero()) View.GONE else View.VISIBLE
        binding.labelWalletUnconfirmed.visibility = binding.walletUnconfirmed.visibility

        // Fill fiat value
        val nodeConnector = WalletStateSyncManager.getInstance()
        if (!nodeConnector.hasFiatValue) {
            binding.walletFiat.visibility = View.GONE
        } else {
            val ergoPrice = nodeConnector.fiatValue.value
            binding.walletFiat.visibility = View.VISIBLE
            binding.walletFiat.amount = ergoPrice * ergoAmount.toDouble()
            binding.walletFiat.setSymbol(nodeConnector.fiatCurrency.uppercase())
        }

        // tokens
        val tokensList = walletDetailsViewModel.uiLogic.tokensList
        binding.cardviewTokens.visibility =
            if (walletDetailsViewModel.uiLogic.hasTokens) View.VISIBLE else View.GONE
        binding.walletTokenNum.text = tokensList.size.toString()

        binding.walletTokenEntries.apply {
            removeAllViews()
            tokensViewList.clear()
            nftTileImages.clear()
            if (wallet.walletConfig.unfoldTokens) {
                val tokenInfoMap = walletDetailsViewModel.uiLogic.tokenInformation
                // tokens already known to be NFTs are shown as a grid of tiles on their own tab
                val nftTokens = ArrayList<Pair<WalletToken, TokenInformation>>()
                // rows and headlines of the NFT grid, to show or hide them with the chosen tab
                val collectibleViews = ArrayList<View>()
                // tokens left out of a long list until the user asks for all of them
                var tokensNotShown = 0
                tokensList.forEach { token ->
                    val knownTokenInfo = tokenInfoMap[token.tokenId!!]
                    if (knownTokenInfo != null && knownTokenInfo.thumbnailType != THUMBNAIL_TYPE_NONE) {
                        nftTokens.add(Pair(token, knownTokenInfo))
                        return@forEach
                    }
                    if (!showAllTokens && tokensViewList.size >= TOKEN_LIST_LIMIT) {
                        tokensNotShown++
                        return@forEach
                    }

                    val itemBinding =
                        EntryWalletTokenDetailsBinding.inflate(
                            layoutInflater,
                            this,
                            true
                        )
                    val walletDetailsView = WalletDetailsTokenEntryView(itemBinding, token)
                    walletDetailsView.bind(tokenInfoMap[token.tokenId!!])
                    tokensViewList.add(walletDetailsView)

                    walletDetailsView.binding.root.setOnClickListener {
                        findNavController().navigateSafe(
                            WalletDetailsFragmentDirections.actionNavigationWalletDetailsToTokenInformationDialogFragment(
                                token.tokenId!!
                            ).setAmount(token.amount ?: 0)
                        )
                    }
                }
                val tileMargin = (4 * resources.displayMetrics.density).toInt()
                val appContext = requireContext().applicationContext
                val cacheFiles = AndroidCacheFiles(appContext)

                // adds rows of NFT tiles at the given position, or at the end when it is null
                fun addNftRows(tokens: List<Pair<WalletToken, TokenInformation>>, position: Int?) {
                    tokens.chunked(NFT_GRID_COLUMNS).forEachIndexed { rowIndex, rowTokens ->
                        val row = LinearLayout(requireContext()).apply {
                            orientation = LinearLayout.HORIZONTAL
                        }
                        collectibleViews.add(row)
                        addView(
                            row,
                            position?.let { it + rowIndex } ?: childCount,
                            LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            )
                        )
                        rowTokens.forEach { (token, tokenInfo) ->
                            val tile = EntryWalletNftBinding.inflate(layoutInflater, row, false)
                            tile.labelNftName.text = tokenInfo.displayName
                            // grey box with an icon for the kind of NFT until a picture is available
                            tile.imgNft.setImageResource(getThumbnailDrawableId(tokenInfo.thumbnailType))
                            // audio and video NFTs: white icon on a colored box
                            val mediaColor = when (tokenInfo.thumbnailType) {
                                THUMBNAIL_TYPE_NFT_AUDIO -> 0xFF6B3FB5.toInt()
                                THUMBNAIL_TYPE_NFT_VID -> 0xFF1F5FBF.toInt()
                                else -> null
                            }
                            if (mediaColor != null) {
                                tile.imgNft.backgroundTintList = ColorStateList.valueOf(mediaColor)
                                tile.imgNft.imageTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
                                tile.imgNft.scaleType = ImageView.ScaleType.FIT_CENTER
                                val iconPadding = (20 * resources.displayMetrics.density).toInt()
                                tile.imgNft.setPadding(iconPadding, iconPadding, iconPadding, iconPadding)
                            }
                            nftTileImages[token.tokenId!!] = tile.imgNft
                            loadNftTilePicture(token.tokenId!!, tokenInfo.thumbnailBytes, tile.imgNft)
                            tile.root.setOnClickListener {
                                findNavController().navigateSafe(
                                    WalletDetailsFragmentDirections.actionNavigationWalletDetailsToTokenInformationDialogFragment(
                                        token.tokenId!!
                                    ).setAmount(token.amount ?: 0)
                                )
                            }
                            row.addView(
                                tile.root,
                                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                    setMargins(tileMargin, tileMargin, tileMargin, tileMargin)
                                }
                            )
                        }
                        // keep the tiles of an incomplete row at the same width
                        repeat(NFT_GRID_COLUMNS - rowTokens.size) {
                            row.addView(
                                Space(requireContext()),
                                LinearLayout.LayoutParams(0, 0, 1f).apply {
                                    setMargins(tileMargin, tileMargin, tileMargin, tileMargin)
                                }
                            )
                        }
                    }
                }

                // NFTs the app could not get a picture for go to their own group at the very end,
                // the others are a grid above the token list
                val (nftsWithoutPicture, nftsToShowFirst) = nftTokens.partition {
                    NftContentCache.hasNoPicture(cacheFiles, it.second)
                }
                nftTokenIdsWithoutPicture.clear()
                nftsWithoutPicture.forEach { nftTokenIdsWithoutPicture.add(it.first.tokenId!!) }
                addNftRows(nftsToShowFirst, 0)
                if (nftsWithoutPicture.isNotEmpty()) {
                    val headline = TextView(requireContext()).apply {
                        setText(R.string.label_nft_no_image)
                        setTextColor(ContextCompat.getColor(context, R.color.darkgrey))
                        textSize = 14f
                        setPadding(tileMargin, tileMargin * 4, tileMargin, tileMargin)
                    }
                    collectibleViews.add(headline)
                    addView(headline)
                    addNftRows(nftsWithoutPicture, null)
                }

                // Tokens and collectibles are on two tabs, tokens first. The NFT tiles are built
                // in both cases, so their pictures are loaded before the tab is opened.
                // The tabs are always there; a wallet holding nothing but NFTs opens on them.
                val collectiblesTab =
                    showCollectibles ?: (nftTokens.isNotEmpty() && tokensViewList.isEmpty())
                collectibleViews.forEach { it.visibility = if (collectiblesTab) View.VISIBLE else View.GONE }
                tokensViewList.forEach {
                    it.binding.root.visibility = if (collectiblesTab) View.GONE else View.VISIBLE
                }
                if (if (collectiblesTab) nftTokens.isEmpty() else tokensViewList.isEmpty()) {
                    addView(TextView(requireContext()).apply {
                        setText(
                            if (collectiblesTab) R.string.label_no_collectibles else R.string.label_no_tokens
                        )
                        setTextColor(ContextCompat.getColor(context, R.color.darkgrey))
                        textSize = 14f
                        gravity = Gravity.CENTER
                        setPadding(tileMargin, tileMargin * 5, tileMargin, tileMargin * 5)
                    })
                }
                // a wallet with hundreds of tokens would make this page endless: the list stops
                // after TOKEN_LIST_LIMIT rows and continues on request
                if (tokensNotShown > 0 && !collectiblesTab) {
                    addView(TextView(requireContext()).apply {
                        text = getString(
                            R.string.label_show_all_tokens,
                            (tokensViewList.size + tokensNotShown).toString()
                        )
                        setTextColor(ContextCompat.getColor(context, R.color.primary))
                        textSize = 15f
                        gravity = Gravity.CENTER
                        setPadding(tileMargin, tileMargin * 3, tileMargin, tileMargin * 3)
                        setOnClickListener {
                            showAllTokens = true
                            onDataChanged()
                        }
                    })
                }
                addView(buildTokenTabs(collectiblesTab), 0)

                // with NFT content downloads turned on in the settings, missing pictures are loaded
                if (nftTokens.isNotEmpty()) {
                    val nftInformation = nftTokens.map { it.second }
                    viewLifecycleOwner.lifecycleScope.launch {
                        val foundNftWithoutPicture = NftContentCache.downloadMissing(
                            nftInformation, Preferences(appContext), cacheFiles
                        )
                        // regroup when NFTs turned out to have no picture
                        if (foundNftWithoutPicture) scheduleTokenListRebuild()
                    }
                }

                val ctx = requireContext()
                walletDetailsViewModel.uiLogic.gatherTokenInformation(
                    AppDatabase.getInstance(ctx).tokenDbProvider,
                    ApiServiceManager.getOrInit(Preferences(ctx))
                )
            }
        }
        if (!wallet.walletConfig.unfoldTokens) {
            val tokenErgoValueSum = getTokenErgoValueSum(tokensList, nodeConnector)
            binding.walletTokenValue.visibility =
                if (tokenErgoValueSum.nanoErgs > 0) View.VISIBLE else View.GONE
            binding.walletTokenValue.setTokenPrice(tokenErgoValueSum, nodeConnector)
        } else {
            binding.walletTokenValue.visibility = View.GONE
        }
        binding.filterTokens.visibility =
            if (wallet.walletConfig.unfoldTokens) View.VISIBLE else View.GONE

        binding.unfoldTokens.setImageResource(
            if (wallet.walletConfig.unfoldTokens)
                R.drawable.ic_chevron_up_24 else R.drawable.ic_chevron_down_24
        )
        binding.cardviewTokens.setOnClickListener {
            val context = it.context
            updateWalletTokensUnfold(context, wallet)
            // we don't need to update UI here - the DB change will trigger rebinding of the card
        }

        // transactions
        refreshShownTransactions()

        startRefreshWhenNeeded()
    }

    // list of token views currently in view
    private val tokensViewList = ArrayList<WalletDetailsTokenEntryView>()

    // tab chosen in the token list: collectibles (NFTs) or tokens, null until the user chose one
    private var showCollectibles: Boolean? = null

    // true when the user asked for the whole token list, see TOKEN_LIST_LIMIT
    private var showAllTokens = false

    /**
     * Two pill shaped tabs on top of the token list
     */
    private fun buildTokenTabs(collectiblesChosen: Boolean): View {
        val density = resources.displayMetrics.density
        val row = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (8 * density).toInt(), 0, (8 * density).toInt())
        }
        fun addTab(textId: Int, chosen: Boolean, collectibles: Boolean) {
            val tab = TextView(requireContext()).apply {
                setText(textId)
                textSize = 15f
                gravity = Gravity.CENTER
                setPadding(0, (8 * density).toInt(), 0, (8 * density).toInt())
                setTextColor(
                    ContextCompat.getColor(context, if (chosen) R.color.onbrand else R.color.text_color)
                )
                background = GradientDrawable().apply {
                    cornerRadius = 100 * density
                    if (chosen) setColor(ContextCompat.getColor(context, R.color.primary))
                    else {
                        setColor(0x00000000)
                        setStroke(density.toInt().coerceAtLeast(1), ContextCompat.getColor(context, R.color.hairline))
                    }
                }
                setOnClickListener {
                    if (!chosen) {
                        showCollectibles = collectibles
                        onDataChanged()
                    }
                }
            }
            row.addView(
                tab,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    val margin = (4 * density).toInt()
                    setMargins(margin, 0, margin, 0)
                }
            )
        }
        addTab(R.string.label_tab_tokens, !collectiblesChosen, false)
        addTab(R.string.label_tab_collectibles, collectiblesChosen, true)
        return row
    }

    // image views of the NFT grid by token id
    private val nftTileImages = HashMap<String, ImageView>()

    // NFTs currently shown in the group "No image available"
    private val nftTokenIdsWithoutPicture = HashSet<String>()

    /**
     * Shows the picture of an NFT on its grid tile: the thumbnail stored with the token
     * information, or the content the user downloaded before (see NftContentCache).
     * Reading and decoding is done off the main thread.
     */
    private fun loadNftTilePicture(tokenId: String, thumbnailBytes: ByteArray?, imageView: ImageView) {
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                try {
                    (thumbnailBytes ?: NftContentCache.read(AndroidCacheFiles(appContext), tokenId))?.let {
                        decodeSampledBitmapFromByteArray(it, 300, 300)
                    }
                } catch (t: Throwable) {
                    null
                }
            }
            if (bitmap != null && nftTileImages[tokenId] === imageView) {
                // the placeholder icon is tinted, the picture is not
                imageView.imageTintList = null
                imageView.setImageBitmap(bitmap)
                imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                // rounded corners of the placeholder box
                imageView.clipToOutline = true
            }
        }
    }

    private fun onTokenInfoChanged(tokenInfoHashMap: HashMap<String, TokenInformation>) {
        // token info changed, or we have the last call from another view instance
        var nftInTokenList = false
        tokensViewList.forEach { view ->
            view.tokenId?.let { tokenId ->
                val tokenInfo = tokenInfoHashMap.get(tokenId)
                tokenInfo?.let {
                    view.addTokenInfo(tokenInfo)
                    if (tokenInfo.thumbnailType != THUMBNAIL_TYPE_NONE) nftInTokenList = true
                }
            }
        }
        // a token shown in the list turned out to be an NFT: it moves to the NFT grid
        if (nftInTokenList) scheduleTokenListRebuild()
    }

    private val rebuildTokenList = Runnable {
        if (_binding != null && walletDetailsViewModel.uiLogic.wallet != null) onDataChanged()
    }

    /**
     * Rebuilds the screen shortly, so that several changes arriving together cause one rebuild
     */
    private fun scheduleTokenListRebuild() {
        _binding?.root?.let {
            it.removeCallbacks(rebuildTokenList)
            it.postDelayed(rebuildTokenList, 600)
        }
    }

    private var currentlyShownTransactionList: List<AddressTransactionWithTokens>? = null

    private fun refreshShownTransactions() {
        val context = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val uiLogic = walletDetailsViewModel.uiLogic
            val transactionList = uiLogic.loadTransactionsToShow(
                AppDatabase.getInstance(context).transactionDbProvider
            )

            val listContentsChanged =
                uiLogic.hasChangedNewTxList(transactionList, currentlyShownTransactionList)

            if (listContentsChanged) binding.transactionList.apply {
                currentlyShownTransactionList = transactionList
                removeAllViews()
                visibility = View.GONE
                transactionList.forEach { tx ->
                    visibility = View.VISIBLE
                    val binding = inflateAddressTransactionEntry(
                        layoutInflater,
                        this,
                        tx,
                        tokenClickListener = { tokenId ->
                            findNavController().navigateSafe(
                                WalletDetailsFragmentDirections.actionNavigationWalletDetailsToTokenInformationDialogFragment(
                                    tokenId
                                )
                            )
                        })
                    binding.layoutTransactionInfo.setOnClickListener {
                        findNavController().navigateSafe(
                            WalletDetailsFragmentDirections.actionNavigationWalletDetailsToTransactionInfoFragment(
                                tx.addressTransaction.txId,
                                tx.addressTransaction.address
                            )
                        )
                    }
                }

                binding.transactionsEmpty.visibility =
                    if (transactionList.isEmpty()) View.VISIBLE else View.GONE
                binding.transactionsMoreButton.visibility =
                    if (transactionList.size == walletDetailsViewModel.uiLogic.maxTransactionsToShow)
                        View.VISIBLE else View.GONE
            }
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun updateWalletTokensUnfold(context: Context, wallet: Wallet) {
        GlobalScope.launch {
            AppDatabase.getInstance(context).walletDao().updateWalletTokensUnfold(
                wallet.walletConfig.id,
                !wallet.walletConfig.unfoldTokens
            )
        }
    }

    private fun enableLayoutChangeAnimations() {
        // set layout change animations. they are not set in the xml to avoid animations for the first
        // time the layout is displayed
        _binding?.let { binding ->
            binding.layoutBalances.layoutTransition = LayoutTransition()
            binding.layoutTokens.layoutTransition = LayoutTransition()
            binding.layoutTokens.layoutTransition.enableTransitionType(LayoutTransition.CHANGING)
            binding.layoutOuter.layoutTransition = LayoutTransition()
            binding.layoutOuter.layoutTransition.enableTransitionType(LayoutTransition.CHANGING)
            binding.layoutTransactions.layoutTransition = LayoutTransition()
            binding.layoutTransactions.layoutTransition.enableTransitionType(LayoutTransition.CHANGING)
        }
    }

    override fun onResume() {
        super.onResume()
        startRefreshWhenNeeded()
    }

    private fun startRefreshWhenNeeded() {
        val context = requireContext()
        walletDetailsViewModel.uiLogic.refreshWhenNeeded(
            Preferences(context),
            AppDatabase.getInstance(context),
            AndroidStringProvider(context),
            rescheduleRefreshJob = { BackgroundSync.rescheduleJob(context) }
        )
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (result != null) {
            result.contents?.let { qrCodeScanned(it) }
        } else {
            super.onActivityResult(requestCode, resultCode, data)
        }
    }

    private fun qrCodeScanned(qrCode: String) {
        walletDetailsViewModel.uiLogic.qrCodeScanned(
            qrCode,
            AndroidStringProvider(requireContext()),
            navigateToColdWalletSigning = { data ->
                findNavController().navigate(
                    WalletDetailsFragmentDirections
                        .actionNavigationWalletDetailsToColdWalletSigningFragment(
                            data,
                            walletDetailsViewModel.wallet!!.walletConfig.id,
                        )
                )
            },
            navigateToErgoPaySigning = { ergoPayRequest ->
                findNavController().navigateSafe(
                    WalletDetailsFragmentDirections.actionNavigationWalletDetailsToErgoPaySigningFragment(
                        ergoPayRequest,
                        walletDetailsViewModel.wallet!!.walletConfig.id,
                        walletDetailsViewModel.selectedIdx ?: -1
                    )
                )
            },
            navigateToSendFundsScreen = { data ->
                findNavController().navigate(
                    WalletDetailsFragmentDirections
                        .actionNavigationWalletDetailsToSendFundsFragment(
                            walletDetailsViewModel.wallet!!.walletConfig.id,
                            walletDetailsViewModel.selectedIdx ?: -1
                        ).setPaymentRequest(data)
                )
            },
            navigateToAuthentication = {
                findNavController().navigate(
                    WalletDetailsFragmentDirections.actionNavigationWalletDetailsToErgoAuthFragment(
                        it
                    ).setWalletId(walletDetailsViewModel.wallet!!.walletConfig.id)
                )
            },
            showErrorMessage = {
                MaterialAlertDialogBuilder(requireContext()).setMessage(it)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            })
    }
}