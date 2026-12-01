package org.ergoplatform.ios.mosaik

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.ergoplatform.ios.ui.*
import org.ergoplatform.mosaik.MosaikLogger
import org.ergoplatform.mosaik.model.ui.input.DropDownList
import org.robovm.apple.coregraphics.CGRect
import org.robovm.apple.foundation.NSData
import org.robovm.apple.foundation.NSIndexPath
import org.robovm.apple.uikit.*

private const val CHOOSER_CELL = "MOSAIK_CHOOSER_CELL"
private const val CHOOSER_IMAGE_SIZE = 36.0

/**
 * Loads the image of a dropdown list entry. Returns null when it can't be loaded or shown.
 * Call on a background thread.
 */
suspend fun CoroutineScope.loadMosaikEntryImage(
    url: String,
    size: Double,
    loadImage: suspend (String, CoroutineScope) -> ByteArray
): UIImage? =
    try {
        val bytes = loadImage(url, this)
        if (bytes.isNotEmpty()) UIImage(NSData(bytes)).scaleToSize(size, size) else null
    } catch (t: Throwable) {
        MosaikLogger.logDebug("Error loading entry image", t)
        null
    }

/**
 * Lets the user choose an entry of a Mosaik [DropDownList] from a list. Entries can have an
 * image and a second line of text, and the list can be filtered (Mosaik 3).
 */
class MosaikChooserViewController(
    private val element: DropDownList,
    private val selectedKey: String?,
    private val loadImage: suspend (String, CoroutineScope) -> ByteArray,
    private val onChoose: (String) -> Unit
) : CoroutineViewController() {

    private val allEntries = element.entries.map { Pair(it.key, it.value) }
    private var shownEntries = allEntries
    private val hasImages = element.entryImages.isNotEmpty()

    // images by url. A null value is an image that could not be loaded.
    private val images = HashMap<String, UIImage?>()
    private val tableView = UITableView(CGRect.Zero())

    override fun viewDidLoad() {
        super.viewDidLoad()

        view.backgroundColor = UIColor.systemBackground()
        val closeButton = addCloseButton()

        val titleLabel = Body1BoldLabel().apply {
            text = element.placeholder ?: ""
            numberOfLines = 1
        }
        view.addSubview(titleLabel)
        titleLabel.topToSuperview(topInset = DEFAULT_MARGIN * 2)
            .leftToSuperview(inset = DEFAULT_MARGIN * 2)
            .rightToLeftOf(closeButton, inset = DEFAULT_MARGIN)

        val searchField = if (element.isSearchable) EndIconTextField().apply {
            autocorrectionType = UITextAutocorrectionType.No
            autocapitalizationType = UITextAutocapitalizationType.None
            returnKeyType = UIReturnKeyType.Search
            clearButtonMode = UITextFieldViewMode.WhileEditing
            getIosSystemImage(IMAGE_SEARCH, UIImageSymbolScale.Small)?.let { image ->
                setCustomActionField(image, action = { becomeFirstResponder() })
            }
            addOnEditingChangedListener { filterEntries(text ?: "") }
            delegate = object : UITextFieldDelegateAdapter() {
                override fun shouldReturn(textField: UITextField?): Boolean {
                    textField?.resignFirstResponder()
                    return true
                }
            }
        } else null

        searchField?.let {
            view.addSubview(it)
            it.topToBottomOf(titleLabel, DEFAULT_MARGIN * 2)
                .widthMatchesSuperview(inset = DEFAULT_MARGIN * 2)
        }

        view.addSubview(tableView)
        tableView.apply {
            widthMatchesSuperview().bottomToSuperview()
                .topToBottomOf(searchField ?: titleLabel, DEFAULT_MARGIN * 2)

            dataSource = EntryDataSource()
            registerReusableCellClass(EntryCell::class.java, CHOOSER_CELL)
            rowHeight = UITableView.getAutomaticDimension()
            estimatedRowHeight = UITableView.getAutomaticDimension()
            keyboardDismissMode = UIScrollViewKeyboardDismissMode.OnDrag
        }
    }

    private fun filterEntries(filter: String) {
        val needle = filter.trim()
        shownEntries = if (needle.isEmpty()) allEntries else allEntries.filter { (key, title) ->
            title.contains(needle, ignoreCase = true)
                    || element.entryDetails[key]?.contains(needle, ignoreCase = true) == true
        }
        tableView.reloadData()
    }

    private fun bindImage(cell: EntryCell, url: String?) {
        cell.imageUrl = url
        if (url == null || images.containsKey(url)) {
            cell.setImage(url?.let { images[it] })
        } else {
            cell.setImage(null)
            viewControllerScope.launch(Dispatchers.IO) {
                val image = loadMosaikEntryImage(url, CHOOSER_IMAGE_SIZE, loadImage)
                runOnMainThread {
                    images[url] = image
                    // the cell may show another entry by now
                    if (cell.imageUrl == url) cell.setImage(image)
                }
            }
        }
    }

    inner class EntryDataSource : UITableViewDataSourceAdapter() {
        override fun getNumberOfRowsInSection(p0: UITableView?, p1: Long): Long {
            return shownEntries.size.toLong()
        }

        override fun getCellForRow(p0: UITableView, p1: NSIndexPath): UITableViewCell {
            val cell = p0.dequeueReusableCell(CHOOSER_CELL)
            (cell as? EntryCell)?.let {
                val (key, title) = shownEntries[p1.row]
                it.bind(key, title, element.entryDetails[key], hasImages, key == selectedKey)
                bindImage(it, element.entryImages[key])
                it.clickListener = { chosenKey ->
                    dismissViewController(true) {
                        onChoose.invoke(chosenKey)
                    }
                }
            }
            return cell
        }

        override fun getNumberOfSections(p0: UITableView?): Long {
            return 1
        }

        override fun canEditRow(p0: UITableView?, p1: NSIndexPath?): Boolean {
            return false
        }

        override fun canMoveRow(p0: UITableView?, p1: NSIndexPath?): Boolean {
            return false
        }
    }

    class EntryCell : AbstractTableViewCell(CHOOSER_CELL) {
        var clickListener: ((key: String) -> Unit)? = null
        var imageUrl: String? = null
        private var key: String? = null

        private lateinit var entryImageView: UIImageView
        private lateinit var titleLabel: Body1Label
        private lateinit var detailsLabel: Body2Label
        private lateinit var rowStack: UIStackView

        override fun setupView() {
            selectionStyle = UITableViewCellSelectionStyle.None

            entryImageView = UIImageView().apply {
                contentMode = UIViewContentMode.ScaleAspectFit
                fixedWidth(CHOOSER_IMAGE_SIZE)
                fixedHeight(CHOOSER_IMAGE_SIZE)
            }
            titleLabel = Body1Label().apply {
                numberOfLines = 1
                lineBreakMode = NSLineBreakMode.TruncatingTail
            }
            detailsLabel = Body2Label().apply {
                numberOfLines = 1
                lineBreakMode = NSLineBreakMode.TruncatingTail
                textColor = UIColor.secondaryLabel()
            }
            val textStack = UIStackView().apply {
                axis = UILayoutConstraintAxis.Vertical
                addArrangedSubview(titleLabel)
                addArrangedSubview(detailsLabel)
            }
            rowStack = UIStackView().apply {
                axis = UILayoutConstraintAxis.Horizontal
                alignment = UIStackViewAlignment.Center
                spacing = DEFAULT_MARGIN * 1.5
                addArrangedSubview(entryImageView)
                addArrangedSubview(textStack)
            }
            contentView.addSubview(rowStack)
            rowStack.topToSuperview(topInset = DEFAULT_MARGIN)
                .bottomToSuperview(bottomInset = DEFAULT_MARGIN)
                .leftToSuperview(inset = DEFAULT_MARGIN * 2)
                .rightToSuperview(inset = DEFAULT_MARGIN * 2)

            contentView.addGestureRecognizer(UITapGestureRecognizer {
                key?.let { clickListener?.invoke(it) }
            })
        }

        fun bind(key: String, title: String, details: String?, hasImage: Boolean, selected: Boolean) {
            this.key = key
            titleLabel.text = title
            detailsLabel.text = details ?: ""
            detailsLabel.isHidden = details.isNullOrEmpty()
            entryImageView.isHidden = !hasImage
            accessoryType =
                if (selected) UITableViewCellAccessoryType.Checkmark else UITableViewCellAccessoryType.None
            tintColor = uiColorErgo
        }

        fun setImage(image: UIImage?) {
            entryImageView.image = image
        }
    }
}
