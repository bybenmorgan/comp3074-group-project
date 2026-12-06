package ca.gbc.comp3074.morgan_ben.group_project

import android.app.DatePickerDialog
import android.content.Intent
import android.graphics.Paint
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Calendar
import java.util.TimeZone

class ChoresActivity : AppCompatActivity() {
    private val store by lazy { HouseholdRepository(this) }
    private val board by viewModels<HouseholdBoardViewModel>()
    private var addDialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!requireHousehold()) return
        val systemBarColor = getColor(R.color.screen_background)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(systemBarColor, systemBarColor),
            navigationBarStyle = SystemBarStyle.light(systemBarColor, systemBarColor)
        )
        setContentView(R.layout.activity_chores)
        watchAccount()
        bindHouseholdChrome(store)
        findViewById<TextView>(R.id.chores_today_date).text = HouseholdRepository.todayLong()
        findViewById<MaterialButton>(R.id.feature_groceries).setOnClickListener {
            startActivity(Intent(this, GroceriesActivity::class.java))
            finish()
        }
        findViewById<MaterialButton>(R.id.feature_pet_care).setOnClickListener {
            startActivity(Intent(this, PetActivity::class.java))
            finish()
        }
        findViewById<MaterialButton>(R.id.feature_expenses).setOnClickListener {
            startActivity(Intent(this, ExpensesActivity::class.java))
            finish()
        }
        findViewById<MaterialButton>(R.id.add_chore).setOnClickListener { showAddDialog() }
        findViewById<MaterialButton>(R.id.chore_retry).setOnClickListener { board.retry() }
        findViewById<MaterialButton>(R.id.chore_discard).setOnClickListener { board.discardFailedSave() }
        board.changed.observe(this) {
            if (!requireHousehold()) return@observe
            bindHouseholdChrome(store)
            renderList()
            if (!board.choreDialogOpen || board.loading || !board.matchesChoreHousehold) {
                addDialog?.dismiss()
            }
            if (board.choreDialogOpen && addDialog == null && board.canEdit) showAddDialog()
        }
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.chores_main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }
    }

    override fun onResume() {
        super.onResume()
        if (!requireHousehold()) return
        bindHouseholdChrome(store)
        board.refresh(chores = true, groceries = false, pet = false)
    }

    private fun showAddDialog() {
        if (!board.canEdit || addDialog != null) return
        board.choreDialogOpen = true
        val members = HouseholdSession.current()?.active?.members.orEmpty()
        val dialogView = layoutInflater.inflate(R.layout.dialog_add_chore, null)
        val titleInput = dialogView.findViewById<EditText>(R.id.chore_title_input)
        val assigneeInput = dialogView.findViewById<Spinner>(R.id.chore_assignee_input)
        val dueInput = dialogView.findViewById<TextView>(R.id.chore_due_input)
        val repeatInput = dialogView.findViewById<Spinner>(R.id.chore_repeat_input)
        val formError = dialogView.findViewById<TextView>(R.id.chore_form_error)
        titleInput.setText(board.choreTitle)
        titleInput.doAfterTextChanged { board.choreTitle = it.toString() }
        fun showDue() {
            dueInput.text = board.choreDueDateMillis?.let {
                getString(R.string.chore_due_date, choreDateText(it))
            } ?: getString(R.string.chore_choose_due)
        }
        showDue()
        dueInput.setOnClickListener {
            val current = Calendar.getInstance().apply {
                board.choreDueDateMillis?.let {
                    timeZone = TimeZone.getTimeZone("UTC")
                    timeInMillis = it
                }
            }
            DatePickerDialog(this, { _, year, month, day ->
                board.choreDueDateMillis = choreDate(year, month, day)
                showDue()
            }, current.get(Calendar.YEAR), current.get(Calendar.MONTH), current.get(Calendar.DAY_OF_MONTH)).show()
        }
        assigneeInput.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf(getString(R.string.chore_select_member)) + members.map {
                if (it.name == it.email) it.email else "${it.name} (${it.email})"
            })
        assigneeInput.setSelection(members.indexOfFirst { it.uid == board.choreAssigneeUid } + 1)
        assigneeInput.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                board.choreAssigneeUid = members.getOrNull(position - 1)?.uid
            }
            override fun onNothingSelected(parent: AdapterView<*>?) { board.choreAssigneeUid = null }
        }
        val repeats = listOf("none", "daily", "weekly")
        repeatInput.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf(getString(R.string.chore_repeat_none), getString(R.string.chore_repeat_daily),
                getString(R.string.chore_repeat_weekly)))
        repeatInput.setSelection(repeats.indexOf(board.choreRepeat).coerceAtLeast(0))
        repeatInput.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                board.choreRepeat = repeats.getOrNull(position).orEmpty()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) { board.choreRepeat = "" }
        }
        val dialog = MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Household_Dialog)
            .setTitle(R.string.chores_add)
            .setView(dialogView)
            .setPositiveButton(R.string.pet_save_appointment, null)
            .setNegativeButton(R.string.pet_cancel) { _, _ -> board.choreDialogOpen = false }
            .create()
        addDialog = dialog
        dialog.setOnCancelListener { board.choreDialogOpen = false }
        dialog.setOnDismissListener { addDialog = null }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val validTitle = validListText(board.choreTitle.trim(), 120)
            titleInput.error = if (validTitle) null else getString(R.string.chore_title_invalid)
            val validMember = HouseholdSession.current()?.active?.members.orEmpty()
                .any { it.uid == board.choreAssigneeUid }
            val validSelections = validMember && validChoreDate(board.choreDueDateMillis) &&
                validChoreRepeat(board.choreRepeat)
            formError.visibility = if (validSelections) View.GONE else View.VISIBLE
            if (validTitle && validSelections) {
                board.addChore(board.choreTitle, board.choreAssigneeUid, board.choreDueDateMillis, board.choreRepeat)
            }
        }
    }

    override fun onDestroy() {
        addDialog?.dismiss()
        super.onDestroy()
    }

    private fun renderList() {
        val list = findViewById<LinearLayout>(R.id.chore_list)
        val empty = findViewById<TextView>(R.id.chore_empty)
        val progress = findViewById<ProgressBar>(R.id.chores_progress)
        val progressCount = findViewById<TextView>(R.id.chores_progress_count)
        list.removeAllViews()
        val items = if (board.ready && board.matchesChoreHousehold) board.chores else emptyList()
        empty.visibility = if (board.ready && items.isEmpty() && board.error == null) View.VISIBLE else View.GONE
        findViewById<MaterialButton>(R.id.add_chore).isEnabled = board.canEdit && items.size < MAX_HOUSEHOLD_LIST
        findViewById<TextView>(R.id.chore_status).apply {
            visibility = if (board.loading || board.saving || board.error != null) View.VISIBLE else View.GONE
            text = getString(board.error ?: if (board.saving) R.string.list_saving else R.string.list_loading)
        }
        findViewById<MaterialButton>(R.id.chore_retry).visibility =
            if (board.error != null && !board.loading && !board.saving) View.VISIBLE else View.GONE
        findViewById<MaterialButton>(R.id.chore_discard).visibility =
            if (board.failedSave) View.VISIBLE else View.GONE
        val inflater = LayoutInflater.from(this)
        items.forEach { item ->
            val row = inflater.inflate(R.layout.item_chore, list, false)
            bindItem(row, item)
            list.addView(row)
        }
        val done = items.count { it.done }
        progress.max = items.size.coerceAtLeast(1)
        progress.progress = done
        progressCount.text = getString(R.string.chores_progress_count, done, items.size)
        findViewById<TextView>(R.id.chores_remaining).text =
            getString(R.string.chores_left, (items.size - done).coerceAtLeast(0))
    }

    private fun bindItem(row: View, item: ChoreItem) {
        val check = row.findViewById<ImageView>(R.id.chore_check)
        val title = row.findViewById<TextView>(R.id.chore_title)
        title.text = item.title
        title.paintFlags = if (item.done) title.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        else title.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
        val name = item.assigneeName(HouseholdSession.current()?.active?.members.orEmpty())
        row.findViewById<TextView>(R.id.chore_assignee).text =
            if (item.assigneeUid == null) name else getString(R.string.chore_assigned_to, name)
        val repeat = when (item.repeat) {
            "daily" -> getString(R.string.chore_repeat_daily)
            "weekly" -> getString(R.string.chore_repeat_weekly)
            else -> ""
        }
        row.findViewById<TextView>(R.id.chore_due_detail).text =
            listOf(item.dueText(), repeat).filter { it.isNotBlank() }.joinToString(" · ")
        val person = name.substringAfter("Assigned to ", name).trim()
        row.findViewById<TextView>(R.id.chore_due).text =
            person.firstOrNull()?.uppercaseChar()?.toString().orEmpty()
        check.setImageResource(if (item.done) R.drawable.ic_checkbox_checked else R.drawable.ic_checkbox)
        row.isEnabled = board.canEdit
        row.setOnClickListener { board.setChoreDone(item.id, !item.done, item.occurrence) }
    }
}
