package ca.gbc.comp3074.morgan_ben.group_project

import android.app.DatePickerDialog
import android.graphics.Paint
import android.app.TimePickerDialog
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

class PetActivity : AppCompatActivity() {
    private val store by lazy { HouseholdRepository(this) }
    private val board by viewModels<HouseholdBoardViewModel>()
    private var renderedHousehold: Household? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!requireHousehold()) return
        val systemBarColor = getColor(R.color.screen_background)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(systemBarColor, systemBarColor),
            navigationBarStyle = SystemBarStyle.light(systemBarColor, systemBarColor)
        )
        setContentView(R.layout.activity_pet)
        watchAccount()
        if (!store.currentHousehold().hasPet) {
            finish()
            return
        }
        renderedHousehold = store.currentHousehold()
        bindHouseholdChrome(store)
        findViewById<TextView>(R.id.pet_name_label).text = store.currentHousehold().petName
        findViewById<MaterialButton>(R.id.feature_chores).setOnClickListener {
            startActivity(Intent(this, ChoresActivity::class.java))
            finish()
        }
        findViewById<MaterialButton>(R.id.feature_groceries).setOnClickListener {
            startActivity(Intent(this, GroceriesActivity::class.java))
            finish()
        }
        findViewById<MaterialButton>(R.id.feature_expenses).setOnClickListener {
            startActivity(Intent(this, ExpensesActivity::class.java))
            finish()
        }
        findViewById<MaterialButton>(R.id.add_appointment).setOnClickListener {
            showAddAppointmentDialog()
        }
        findViewById<MaterialButton>(R.id.pet_retry).setOnClickListener { board.retry() }
        findViewById<MaterialButton>(R.id.pet_discard).setOnClickListener { board.discardFailedSave() }
        board.changed.observe(this) {
            if (!requireHousehold()) return@observe
            if (!store.currentHousehold().hasPet) {
                finish()
                return@observe
            }
            bindHouseholdChrome(store)
            renderPet()
        }
        renderPet()
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.pet_main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }
    }

    override fun onResume() {
        super.onResume()
        if (!requireHousehold()) return
        val current = store.currentHousehold()
        if (!current.hasPet) finish()
        else if (current != renderedHousehold) recreate()
        else board.refresh(chores = false, groceries = false, pet = true)
    }

    private fun bindTask(rowId: Int, key: String, title: String, detail: String) {
        val row = findViewById<View>(rowId)
        val record = board.pet.task(key)
        val titleView = row.findViewById<TextView>(R.id.pet_task_title)
        titleView.text = title
        titleView.paintFlags = if (record.done) titleView.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        else titleView.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
        row.findViewById<TextView>(R.id.pet_task_subtitle).text = if (record.done) doneBy(record) else detail
        val check = row.findViewById<ImageView>(R.id.pet_task_check)
        val done = row.findViewById<TextView>(R.id.pet_task_done)
        updateCheck(check, done, title, record.done)
        row.setOnClickListener { board.setPetTask(key, !record.done) }
        row.isEnabled = board.canEdit
    }

    private fun doneBy(record: PetTaskRecord): String {
        val whenText = if (record.atMillis > 0) formatTimeKey(
            "%02d:%02d".format(
                Calendar.getInstance().apply { timeInMillis = record.atMillis }.get(Calendar.HOUR_OF_DAY),
                Calendar.getInstance().apply { timeInMillis = record.atMillis }.get(Calendar.MINUTE)
            )
        ) else ""
        return when {
            record.by.isNotBlank() && whenText.isNotBlank() -> getString(R.string.pet_task_by, record.by, whenText)
            record.by.isNotBlank() -> record.by
            whenText.isNotBlank() -> whenText
            else -> getString(R.string.pet_done)
        }
    }

    private fun updateCheck(check: ImageView, done: TextView, title: String, checked: Boolean) {
        check.setImageResource(if (checked) R.drawable.ic_checkbox_checked else R.drawable.ic_checkbox)
        done.visibility = if (checked) View.VISIBLE else View.GONE
        check.contentDescription = getString(
            if (checked) R.string.pet_task_checked else R.string.pet_task_unchecked,
            title
        )
    }

    private fun showAddAppointmentDialog() {
        if (!board.canEdit) return
        val dialogView = layoutInflater.inflate(R.layout.dialog_add_appointment, null)
        val titleInput = dialogView.findViewById<EditText>(R.id.appointment_title_input)
        val dateInput = dialogView.findViewById<EditText>(R.id.appointment_date_input)
        val timeInput = dialogView.findViewById<EditText>(R.id.appointment_time_input)
        var dateKey = HouseholdRepository.todayKey()
        var timeKey = "14:00"
        fun showWhen() {
            dateInput.setText(mediumDate(dateKey))
            timeInput.setText(formatTimeKey(timeKey))
        }
        showWhen()
        listOf(dateInput, timeInput).forEach { field ->
            field.keyListener = null
            field.isFocusable = false
            field.isClickable = true
        }
        dateInput.setOnClickListener {
            val current = calendarFromDateKey(dateKey)
            DatePickerDialog(this, { _, year, month, day ->
                dateKey = "%04d-%02d-%02d".format(year, month + 1, day)
                showWhen()
            }, current.get(Calendar.YEAR), current.get(Calendar.MONTH), current.get(Calendar.DAY_OF_MONTH)).show()
        }
        timeInput.setOnClickListener {
            val parts = timeKey.split(":")
            TimePickerDialog(this, { _, hour, minute ->
                timeKey = "%02d:%02d".format(hour, minute)
                showWhen()
            }, parts[0].toInt(), parts[1].toInt(), false).show()
        }
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Household_Dialog)
            .setTitle(R.string.pet_add_appointment)
            .setView(dialogView)
            .setPositiveButton(R.string.pet_save_appointment) { _, _ ->
                val title = titleInput.text.toString().trim().ifEmpty {
                    getString(R.string.pet_appointment_default_title)
                }
                board.addAppointment(title, dateInput.text.toString(), timeInput.text.toString(), dateKey, timeKey)
            }
            .setNegativeButton(R.string.pet_cancel, null)
            .show()
    }

    private fun renderPet() {
        bindTask(
            R.id.task_morning_walk,
            HouseholdRepository.PET_MORNING_WALK,
            getString(R.string.pet_morning_walk),
            getString(R.string.pet_morning_walk_detail)
        )
        bindTask(
            R.id.task_night_walk,
            HouseholdRepository.PET_NIGHT_WALK,
            getString(R.string.pet_night_walk),
            getString(R.string.pet_night_walk_detail)
        )
        bindTask(
            R.id.task_breakfast,
            HouseholdRepository.PET_BREAKFAST,
            getString(R.string.pet_breakfast),
            getString(R.string.pet_breakfast_detail)
        )
        bindTask(
            R.id.task_dinner,
            HouseholdRepository.PET_DINNER,
            getString(R.string.pet_dinner),
            getString(R.string.pet_dinner_detail)
        )
        bindTask(
            R.id.task_medication,
            HouseholdRepository.PET_MEDICATION,
            getString(R.string.pet_medication),
            getString(R.string.pet_medication_detail)
        )
        renderHistory()
        val list = findViewById<LinearLayout>(R.id.appointment_list)
        val empty = findViewById<TextView>(R.id.appointment_empty)
        list.removeAllViews()
        val appointments = if (board.ready) board.appointments else emptyList()
        empty.visibility = if (board.ready && appointments.isEmpty() && board.error == null) View.VISIBLE else View.GONE
        findViewById<MaterialButton>(R.id.add_appointment).isEnabled =
            board.canEdit && appointments.size < MAX_HOUSEHOLD_LIST
        findViewById<TextView>(R.id.pet_status).apply {
            visibility = if (board.loading || board.saving || board.error != null) View.VISIBLE else View.GONE
            text = getString(board.error ?: if (board.saving) R.string.list_saving else R.string.list_loading)
        }
        findViewById<MaterialButton>(R.id.pet_retry).visibility =
            if (board.error != null && !board.loading && !board.saving) View.VISIBLE else View.GONE
        findViewById<MaterialButton>(R.id.pet_discard).visibility =
            if (board.failedSave) View.VISIBLE else View.GONE
        val doneCount = petTaskKeys.count { board.ready && board.pet.checked(it) }
        val status = when {
            !board.ready -> getString(R.string.list_loading)
            doneCount == 0 -> getString(R.string.pet_today_none)
            doneCount == petTaskKeys.size -> getString(R.string.pet_today_all)
            else -> getString(R.string.pet_today_some, doneCount, petTaskKeys.size)
        }
        findViewById<TextView>(R.id.pet_name_label).text = getString(
            R.string.pet_header_status,
            store.currentHousehold().petName.ifBlank { getString(R.string.pet_name) },
            status
        )
        findViewById<ProgressBar>(R.id.pet_progress).progress = if (board.ready) doneCount else 0
        findViewById<TextView>(R.id.pet_today_status).text =
            if (!board.ready) status else getString(R.string.pet_today_count, doneCount, petTaskKeys.size)
        val inflater = LayoutInflater.from(this)
        appointments.forEach { item ->
            val row = inflater.inflate(R.layout.item_pet_appointment, list, false)
            row.findViewById<TextView>(R.id.appointment_title).text = item.title
            row.findViewById<TextView>(R.id.appointment_time).text = item.time
            row.findViewById<TextView>(R.id.appointment_date).text = item.date
            list.addView(row)
        }
    }

    private fun renderHistory() {
        val history = if (board.ready) board.petHistory else emptyList()
        val list = findViewById<LinearLayout>(R.id.pet_history_list)
        list.removeAllViews()
        fun addLine(text: String) {
            list.addView(TextView(this).apply {
                setTextAppearance(R.style.TextAppearance_Household_Caption)
                setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
                this.text = text
            })
        }
        if (board.ready && history.isEmpty() && board.error == null) addLine(getString(R.string.pet_no_activity))
        val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        fun details(record: PetActivityRecord): String = getString(
            R.string.pet_task_by, record.by, format.format(Date(record.atMillis))
        )
        fun lastText(keys: List<String>): String = when {
            !board.ready -> getString(R.string.list_loading)
            else -> lastPetActivity(history, keys)?.let(::details)
                ?: getString(R.string.pet_no_recent_completion)
        }
        findViewById<TextView>(R.id.pet_last_walked).text = getString(R.string.pet_last_walked,
            lastText(listOf(HouseholdRepository.PET_MORNING_WALK, HouseholdRepository.PET_NIGHT_WALK)))
        findViewById<TextView>(R.id.pet_last_fed).text = getString(R.string.pet_last_fed,
            lastText(listOf(HouseholdRepository.PET_BREAKFAST, HouseholdRepository.PET_DINNER)))
        history.forEach { record ->
            val title = getString(when (record.key) {
                HouseholdRepository.PET_MORNING_WALK -> R.string.pet_morning_walk
                HouseholdRepository.PET_NIGHT_WALK -> R.string.pet_night_walk
                HouseholdRepository.PET_BREAKFAST -> R.string.pet_breakfast
                HouseholdRepository.PET_DINNER -> R.string.pet_dinner
                else -> R.string.pet_medication
            })
            addLine(getString(if (record.checked) R.string.pet_activity_done else R.string.pet_activity_corrected,
                title, record.by, format.format(Date(record.atMillis))))
        }
    }

    private fun mediumDate(dateKey: String): String {
        val calendar = calendarFromDateKey(dateKey)
        return DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(calendar.timeInMillis))
    }

    private fun calendarFromDateKey(dateKey: String): Calendar {
        val parts = dateKey.split("-")
        return Calendar.getInstance().apply {
            set(
                parts.getOrNull(0)?.toIntOrNull() ?: get(Calendar.YEAR),
                (parts.getOrNull(1)?.toIntOrNull() ?: (get(Calendar.MONTH) + 1)) - 1,
                parts.getOrNull(2)?.toIntOrNull() ?: get(Calendar.DAY_OF_MONTH),
                0,
                0,
                0
            )
            set(Calendar.MILLISECOND, 0)
        }
    }
}
