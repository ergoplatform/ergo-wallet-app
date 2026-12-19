package org.ergoplatform.android.wallet

import android.os.Bundle
import android.view.*
import android.view.animation.Animation
import android.view.animation.AnimationUtils
import androidx.fragment.app.Fragment
import androidx.fragment.app.findFragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import org.ergoplatform.ErgoAmount
import org.ergoplatform.WalletStateSyncManager
import org.ergoplatform.android.*
import org.ergoplatform.android.databinding.CardWalletBinding
import org.ergoplatform.android.databinding.EntryWalletTokenBinding
import org.ergoplatform.android.databinding.FragmentWalletBinding
import org.ergoplatform.android.tokens.inflateAndBindTokenView
import org.ergoplatform.android.tokens.setTokenPrice
import org.ergoplatform.android.ui.AndroidStringProvider
import org.ergoplatform.android.ui.navigateSafe
import org.ergoplatform.persistance.Wallet
import org.ergoplatform.persistance.WalletConfig
import org.ergoplatform.tokens.fillTokenOverview
import org.ergoplatform.tokens.getTokenErgoValueSum
import org.ergoplatform.utils.formatFiatToString
import org.ergoplatform.utils.getTimeSpanString
import org.ergoplatform.wallet.*
import java.util.*


class WalletFragment : Fragment(), WalletChooserCallback {

    private var _binding: FragmentWalletBinding? = null

    // save last shown wallet list in case view is destroyed
    // this is to preserve user's scroll position
    private var lastWalletList: List<Wallet> = emptyList()

    // balance hero: true when the wallet chooser was opened for sending, false for receiving
    private var heroChooserForSend = false

    // This property is only valid between onCreateView and
    // onDestroyView.
    private val binding get() = _binding!!

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(true)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentWalletBinding.inflate(inflater, container, false)
        binding.recyclerview.layoutManager = LinearLayoutManager(requireContext())
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val walletAdapter = WalletAdapter(lastWalletList)
        binding.recyclerview.adapter = walletAdapter
        AppDatabase.getInstance(requireContext()).walletDao().getWalletsWithStates()
            .observe(viewLifecycleOwner,
                {
                    val walletList = it.map { it.toModel() }
                    walletAdapter.walletList = walletList.sortedByDisplayName()
                    lastWalletList = walletAdapter.walletList
                    updateBalanceHero()

                    // Without a wallet the screen shows the ways to add one and nothing else:
                    // no price and sync row, no buttons in the toolbar
                    binding.statusRow.visibility =
                        if (walletList.isEmpty()) View.GONE else View.VISIBLE
                    requireActivity().invalidateOptionsMenu()
                    binding.recyclerview.visibility =
                        if (walletList.isEmpty()) View.GONE else View.VISIBLE
                    binding.emptyView.root.visibility =
                        if (walletList.isEmpty()) View.VISIBLE else View.GONE
                })

        binding.emptyView.cardRestoreWallet.setOnClickListener {
            findNavController().navigate(R.id.restoreWalletFragmentDialog)
        }
        binding.emptyView.cardReadonlyWallet.setOnClickListener {
            NavHostFragment.findNavController(requireParentFragment())
                .navigate(R.id.addReadOnlyWalletFragmentDialog)
        }

        binding.emptyView.cardCreateWallet.setOnClickListener {
            NavHostFragment.findNavController(requireParentFragment())
                .navigate(R.id.createWalletDialog)
        }

        binding.buttonHeroReceive.setOnClickListener { onBalanceHeroAction(false) }
        binding.buttonHeroSend.setOnClickListener { onBalanceHeroAction(true) }
        val nodeConnector = WalletStateSyncManager.getInstance()
        val rotateAnimation =
            AnimationUtils.loadAnimation(requireContext(), R.anim.rotate_indefinitely)
        rotateAnimation.setAnimationListener(object : Animation.AnimationListener {
            override fun onAnimationStart(animation: Animation?) {

            }

            override fun onAnimationEnd(animation: Animation?) {

            }

            override fun onAnimationRepeat(animation: Animation?) {
                if (!nodeConnector.isRefreshing.value) {
                    binding.ergoLogoBack.clearAnimation()
                }
            }

        })
        binding.swipeRefreshLayout.setOnRefreshListener {
            val context = requireContext()
            if (!nodeConnector.refreshByUser(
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
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {

                launch {
                    nodeConnector.isRefreshing.collect { isRefreshing ->
                        // balance is dimmed while new data is loaded
                        binding.totalBalance.alpha = if (isRefreshing) 0.4f else 1f
                        binding.totalFiat.alpha = binding.totalBalance.alpha
                        if (!isRefreshing) {
                            binding.swipeRefreshLayout.isRefreshing = false
                            binding.connectionError.visibility =
                                if (nodeConnector.lastHadError) View.VISIBLE else View.GONE
                            refreshTimeSinceSyncLabel()
                        } else {
                            binding.ergoLogoBack.clearAnimation()
                            binding.ergoLogoBack.startAnimation(rotateAnimation)
                        }
                    }
                }
                launch {
                    nodeConnector.fiatValue.collect { value ->
                        if (value == 0f) {
                            binding.ergoPrice.visibility = View.GONE
                        } else {
                            binding.ergoPrice.visibility = View.VISIBLE
                            binding.ergoPrice.text = getString(R.string.label_erg_price) + " " +
                                    formatFiatToString(
                                        value.toDouble(),
                                        nodeConnector.fiatCurrency,
                                        AndroidStringProvider(requireContext())
                                    )
                        }
                        updateBalanceHero()
                    }
                }
            }
        }
    }

    /**
     * Fills the balance hero with the sum over all wallets
     */
    private fun updateBalanceHero() {
        val binding = _binding ?: return
        val prefs = Preferences(requireContext())
        // The card can be turned off in the settings. With a single wallet it would only
        // repeat what the wallet card says, so it needs at least two.
        val showHero = lastWalletList.size > 1 && prefs.showBalanceHero
        binding.heroCard.visibility = if (showHero) View.VISIBLE else View.GONE
        // Send and Receive are on the balance card. The wallet cards only carry them when
        // that card is not shown, so they are always within reach on this screen.
        (binding.recyclerview.adapter as? WalletAdapter)?.showTransactionButtons = !showHero
        if (!showHero) return

        val hideBalances = prefs.hideBalances
        val totalBalance = ErgoAmount(lastWalletList.sumOf { it.getBalanceForAllAddresses() })
        binding.totalBalance.text =
            if (hideBalances) "••••••"
            else totalBalance.toStringGrouped()

        val nodeConnector = WalletStateSyncManager.getInstance()
        if (hideBalances || !nodeConnector.hasFiatValue) {
            binding.totalFiat.visibility = View.GONE
        } else {
            binding.totalFiat.visibility = View.VISIBLE
            binding.totalFiat.text = "≈ " + formatFiatToString(
                nodeConnector.fiatValue.value * totalBalance.toDouble(),
                nodeConnector.fiatCurrency,
                AndroidStringProvider(requireContext())
            )
        }
    }

    /**
     * Send or receive from the balance hero: goes straight to the wallet when there is only one,
     * asks which wallet to use otherwise
     */
    private fun onBalanceHeroAction(send: Boolean) {
        val wallets = lastWalletList
        if (wallets.size == 1) {
            navigateFromBalanceHero(wallets.first().walletConfig.id, send)
        } else if (wallets.size > 1) {
            heroChooserForSend = send
            ChooseWalletListBottomSheetDialog().show(childFragmentManager, null)
        }
    }

    override fun onWalletChosen(walletConfig: WalletConfig) {
        navigateFromBalanceHero(walletConfig.id, heroChooserForSend)
    }

    private fun navigateFromBalanceHero(walletId: Int, send: Boolean) {
        findNavController().navigateSafe(
            if (send)
                WalletFragmentDirections.actionNavigationWalletToSendFundsFragment(walletId)
            else
                WalletFragmentDirections.actionNavigationWalletToReceiveToWalletFragment(walletId)
        )
    }

    private fun refreshTimeSinceSyncLabel() {
        val nodeConnector = WalletStateSyncManager.getInstance()
        val lastRefresMs = nodeConnector.lastRefreshMs
        binding.synctime.text = if (lastRefresMs > 0) getString(
            R.string.label_last_sync,
            getTimeSpanString(
                (System.currentTimeMillis() - lastRefresMs) / 1000L,
                AndroidStringProvider(requireContext())
            )
        )
        else null
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.fragment_wallet, menu)
    }

    override fun onPrepareOptionsMenu(menu: Menu) {
        super.onPrepareOptionsMenu(menu)
        // no buttons as long as there is no wallet
        val hasWallets = lastWalletList.isNotEmpty()
        for (i in 0 until menu.size()) menu.getItem(i).isVisible = hasWallets
        menu.findItem(R.id.menu_hide_balances)?.setIcon(
            if (context?.let { Preferences(it).hideBalances } == true) R.drawable.ic_visibility_off_24
            else R.drawable.ic_visibility_24
        )
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_hide_balances -> {
                val prefs = Preferences(requireContext())
                prefs.hideBalances = !prefs.hideBalances
                updateBalanceHero()
                // wallet cards mask their balances as well
                binding.recyclerview.adapter?.notifyDataSetChanged()
                requireActivity().invalidateOptionsMenu()
                return true
            }
            R.id.menu_scan_qr -> {
                (requireActivity() as? MainActivity)?.scanQrCode()
                return true
            }
            R.id.menu_add_wallet -> {
                findNavController().navigateSafe(WalletFragmentDirections.actionToAddWalletChooserFragment())
                return true
            }
            else -> {
                return super.onOptionsItemSelected(item)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshTimeSinceSyncLabel()
        val context = requireContext()
        WalletStateSyncManager.getInstance().refreshWhenNeeded(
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
}

class WalletAdapter(initWalletList: List<Wallet>) :
    RecyclerView.Adapter<WalletViewHolder>() {
    var walletList: List<Wallet> = initWalletList
        set(value) {
            val diffCallback = WalletDiffCallback(field, value)
            field = value
            val diffResult = DiffUtil.calculateDiff(diffCallback)
            diffResult.dispatchUpdatesTo(this)
        }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): WalletViewHolder {
        val cardWalletBinding =
            CardWalletBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        val cardViewHolder = WalletViewHolder(cardWalletBinding)
        return cardViewHolder
    }

    // whether the cards have their own Send and Receive buttons
    var showTransactionButtons: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                notifyDataSetChanged()
            }
        }

    override fun onBindViewHolder(holder: WalletViewHolder, position: Int) {
        holder.bind(walletList.get(position), showTransactionButtons)
    }

    override fun getItemCount(): Int {
        return walletList.size
    }

}

class WalletViewHolder(val binding: CardWalletBinding) : RecyclerView.ViewHolder(binding.root) {
    fun bind(wallet: Wallet, showTransactionButtons: Boolean = true) {
        binding.buttonReceive.visibility = if (showTransactionButtons) View.VISIBLE else View.GONE
        binding.buttonSend.visibility = binding.buttonReceive.visibility
        binding.walletName.text = wallet.walletConfig.displayName
        val walletBalance = ErgoAmount(wallet.getBalanceForAllAddresses())
        binding.walletBalance.setAmount(walletBalance.toBigDecimal())
        binding.walletLogo.setImageResource(if (wallet.isReadOnly()) R.drawable.ic_add_readonly_24 else R.drawable.ic_wallet_24)

        // Fill token headline
        val tokens = wallet.getTokensForAllAddresses()
        val tokenCount = tokens.size
        binding.walletTokenNum.text = tokenCount.toString()
        binding.walletTokenNum.visibility = if (tokenCount == 0) View.GONE else View.VISIBLE
        binding.labelTokenNum.visibility = binding.walletTokenNum.visibility
        binding.walletTokenUnfold.visibility = binding.walletTokenNum.visibility
        binding.walletTokenEntries.visibility =
            if (tokenCount == 0 || !wallet.walletConfig.unfoldTokens) View.GONE else View.VISIBLE
        binding.walletTokenUnfold.setImageResource(
            if (wallet.walletConfig.unfoldTokens)
                R.drawable.ic_remove_circle_24 else R.drawable.ic_add_circle_24
        )

        // Fill unconfirmed fields
        val unconfirmed = wallet.getUnconfirmedBalanceForAllAddresses()
        binding.walletUnconfirmed.setAmount(ErgoAmount(unconfirmed).toBigDecimal())
        binding.walletUnconfirmed.visibility = if (unconfirmed == 0L) View.GONE else View.VISIBLE
        binding.labelWalletUnconfirmed.visibility = binding.walletUnconfirmed.visibility

        // Set button listeners
        val navigateToDetailsView: (v: View) -> Unit = {
            NavHostFragment.findNavController(itemView.findFragment())
                .navigateSafe(
                    WalletFragmentDirections.actionNavigationWalletToNavigationWalletDetails(
                        wallet.walletConfig.id
                    )
                )
        }
        binding.cardView.setOnClickListener(navigateToDetailsView)
        binding.buttonDetails.setOnClickListener(navigateToDetailsView)

        binding.buttonReceive.setOnClickListener {
            NavHostFragment.findNavController(itemView.findFragment())
                .navigateSafe(
                    WalletFragmentDirections.actionNavigationWalletToReceiveToWalletFragment(
                        wallet.walletConfig.id
                    )
                )
        }

        binding.buttonSend.setOnClickListener {
            NavHostFragment.findNavController(itemView.findFragment())
                .navigateSafe(
                    WalletFragmentDirections.actionNavigationWalletToSendFundsFragment(
                        wallet.walletConfig.id
                    )
                )
        }

        binding.walletSettings.setOnClickListener {
            NavHostFragment.findNavController(itemView.findFragment())
                .navigateSafe(
                    WalletFragmentDirections.actionNavigationWalletToWalletConfigFragment(
                        wallet.walletConfig.id
                    )
                )
        }

        val launchUnfoldTokenFieldChange: (v: View) -> Unit = {
            GlobalScope.launch {
                AppDatabase.getInstance(it.context).walletDao().updateWalletTokensUnfold(
                    wallet.walletConfig.id,
                    !wallet.walletConfig.unfoldTokens
                )
                // we don't need to update UI here - the DB change will trigger a rebind of the card
            }
        }
        binding.walletTokenUnfold.setOnClickListener(launchUnfoldTokenFieldChange)
        binding.labelTokenNum.setOnClickListener(launchUnfoldTokenFieldChange)
        binding.walletTokenNum.setOnClickListener(launchUnfoldTokenFieldChange)

        // Fill fiat value
        val nodeConnector = WalletStateSyncManager.getInstance()
        if (!nodeConnector.hasFiatValue) {
            binding.walletFiat.visibility = View.GONE
        } else {
            val ergoPrice = nodeConnector.fiatValue.value
            binding.walletFiat.visibility = View.VISIBLE
            binding.walletFiat.amount = ergoPrice * walletBalance.toDouble()
            val fiatSymbol = nodeConnector.fiatCurrency.uppercase()
            binding.walletFiat.setSymbol(fiatSymbol)
        }

        // Fill token entries
        val tokenValueToShow = if (binding.walletTokenNum.visibility == View.VISIBLE)
            getTokenErgoValueSum(tokens, nodeConnector) else ErgoAmount.ZERO
        binding.walletTokenValue.visibility =
            if (tokenValueToShow.nanoErgs > 0) View.VISIBLE else View.GONE
        binding.walletTokenValue.setTokenPrice(tokenValueToShow, nodeConnector)
        binding.walletTokenEntries.apply {
            removeAllViews()

            if (wallet.walletConfig.unfoldTokens) {
                val layoutInflater = LayoutInflater.from(context)
                fillTokenOverview(tokens, {
                    inflateAndBindTokenView(it, this, layoutInflater)
                }, { moreToShowNum ->
                    val itemBinding =
                        EntryWalletTokenBinding.inflate(
                            LayoutInflater.from(itemView.context),
                            this,
                            true
                        )

                    itemBinding.labelTokenName.setText(R.string.label_more_tokens)
                    itemBinding.labelTokenVal.text =
                        "+" + moreToShowNum.toString()
                    itemBinding.root.background = null // no selectable item background
                })
            }
        }

        // balances are masked when the user chose to hide them on the overview
        val hideBalances = Preferences(itemView.context).hideBalances
        binding.walletBalance.visibility = if (hideBalances) View.INVISIBLE else View.VISIBLE
        binding.walletBalanceHidden.visibility = if (hideBalances) View.VISIBLE else View.GONE
        if (hideBalances) {
            binding.walletFiat.visibility = View.GONE
            binding.walletUnconfirmed.visibility = View.GONE
            binding.labelWalletUnconfirmed.visibility = View.GONE
            binding.walletTokenValue.visibility = View.GONE
            binding.walletTokenEntries.visibility = View.GONE
        }
    }

}

class WalletDiffCallback(val oldList: List<Wallet>, val newList: List<Wallet>) :
    DiffUtil.Callback() {
    override fun getOldListSize(): Int {
        return oldList.size
    }

    override fun getNewListSize(): Int {
        return newList.size
    }

    override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
        return oldList.get(oldItemPosition).walletConfig.id == newList.get(newItemPosition).walletConfig.id
    }

    override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
        // always redraw
        return false
    }

}