package ca.gbc.comp3074.morgan_ben.group_project

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.firebase.auth.FirebaseAuth
import kotlin.math.abs

class MainActivity : AppCompatActivity() {
    private val store by lazy { HouseholdRepository(this) }
    private val board by viewModels<HouseholdBoardViewModel>()
    private var expenseRequest = 0
    private var expenseFailed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!requireHousehold()) return
        val systemBarColor = getColor(R.color.screen_background)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(systemBarColor, systemBarColor),
            navigationBarStyle = SystemBarStyle.light(systemBarColor, systemBarColor)
        )
        setContentView(R.layout.activity_main)
        watchAccount()
        bindHouseholdChrome(store)
        findViewById<MaterialButton>(R.id.feature_chores).setOnClickListener {
            startActivity(Intent(this, ChoresActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.feature_groceries).setOnClickListener {
            startActivity(Intent(this, GroceriesActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.feature_pet_care).setOnClickListener {
            startActivity(Intent(this, PetActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.feature_expenses).setOnClickListener {
            startActivity(Intent(this, ExpensesActivity::class.java))
        }
        findViewById<View>(R.id.dashboard_expenses).setOnClickListener {
            startActivity(Intent(this, ExpensesActivity::class.java))
        }
        findViewById<View>(R.id.up_next_see_all).setOnClickListener {
            startActivity(Intent(this, ChoresActivity::class.java))
        }
        findViewById<View>(R.id.notice_add).setOnClickListener {
            startActivity(Intent(this, GroceriesActivity::class.java))
        }
        findViewById<View>(R.id.pet_status_card).setOnClickListener {
            startActivity(Intent(this, PetActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.dashboard_expense_retry).setOnClickListener {
            if (!requireHousehold()) return@setOnClickListener
            refreshExpenses()
            board.refresh()
        }
        board.changed.observe(this) {
            if (!requireHousehold()) return@observe
            bindHouseholdChrome(store)
            bindDashboard()
        }
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }
    }

    override fun onResume() {
        super.onResume()
        if (!requireHousehold()) return
        bindHouseholdChrome(store)
        bindDashboard()
        showActiveHousehold()
        board.refresh()
        refreshExpenses()
    }

    override fun onPause() {
        expenseRequest++
        super.onPause()
    }

    private fun refreshExpenses() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val householdId = HouseholdSession.current()?.active?.id ?: return
        val version = HouseholdSession.generation
        val ticket = ++expenseRequest
        findViewById<TextView>(R.id.dashboard_expense_label).setText(R.string.expense_net_zero)
        findViewById<TextView>(R.id.dashboard_expense_balance).setText(R.string.expense_balance_unknown)
        findViewById<TextView>(R.id.dashboard_expense_caption).setText(R.string.expense_loading)
        expenseFailed = false
        showDashboardRetry()
        FirestoreHouseholds(uid).load().addOnCompleteListener(this) { membership ->
            if (ticket != expenseRequest || !HouseholdSession.isCurrent(uid, version) ||
                HouseholdSession.current()?.active?.id != householdId) return@addOnCompleteListener
            if (!membership.isSuccessful) {
                expenseFailed = true
                showExpenseError()
                return@addOnCompleteListener
            }
            HouseholdSession.accept(uid, version, membership.result)
            if (!requireHousehold()) return@addOnCompleteListener
            bindHouseholdChrome(store)
            bindDashboard()
            val activeId = store.currentHousehold().id
            FirestoreExpenses(activeId, uid).load().addOnCompleteListener(this) expensesLoaded@ { expenses ->
                if (ticket != expenseRequest || !HouseholdSession.isCurrent(uid, version) ||
                    HouseholdSession.current()?.active?.id != activeId) return@expensesLoaded
                if (!expenses.isSuccessful) {
                    expenseFailed = true
                    showExpenseError()
                    return@expensesLoaded
                }
                expenseFailed = false
                showDashboardRetry()
                val balance = expenseDebts(uid, expenses.result).values.sum()
                findViewById<TextView>(R.id.dashboard_expense_label).setText(R.string.expense_net_zero)
                findViewById<TextView>(R.id.dashboard_expense_balance).text = expenseMoney(abs(balance))
                findViewById<TextView>(R.id.dashboard_expense_caption).setText(when {
                    balance > 0 -> R.string.expense_you_owe_short
                    balance < 0 -> R.string.expense_owed_short
                    else -> R.string.expense_settled_line
                })
            }
        }
    }

    private fun showExpenseError() {
        findViewById<TextView>(R.id.dashboard_expense_label).setText(R.string.expense_net_zero)
        findViewById<TextView>(R.id.dashboard_expense_caption).setText(R.string.expense_load_failed)
        showDashboardRetry()
    }

    private fun showDashboardRetry() {
        val boardFailed = board.error != null && !board.loading && !board.saving
        findViewById<View>(R.id.dashboard_expense_retry).visibility =
            if (expenseFailed || boardFailed) View.VISIBLE else View.GONE
    }

    private fun bindDashboard() {
        findViewById<TextView>(R.id.events_day).text = HouseholdRepository.todayPretty()
        findViewById<TextView>(R.id.events_date).visibility = View.GONE

        showDashboardRetry()
        showActiveHousehold()
        val groceries = if (board.ready) board.groceries else emptyList()
        val neededGroceries = groceries.filter { !it.checked }.map { it.name }
        findViewById<TextView>(R.id.notice_one).text = when {
            !board.ready && board.error != null -> getString(board.error!!)
            !board.ready -> getString(R.string.list_loading)
            board.error != null -> getString(board.error!!)
            groceries.isEmpty() -> getString(R.string.dashboard_no_groceries)
            neededGroceries.isEmpty() -> getString(R.string.notice_all_caught_up)
            else -> getString(R.string.notice_need_item, neededGroceries[0])
        }
        findViewById<TextView>(R.id.notice_two).apply {
            visibility = if (board.ready && board.error == null && neededGroceries.size > 1) {
                View.VISIBLE
            } else View.GONE
            text = neededGroceries.getOrNull(1)?.let { getString(R.string.notice_need_item, it) }
        }

        val household = store.currentHousehold()
        val petLabel = household.petName.ifBlank { getString(R.string.nav_pets) }
        findViewById<TextView>(R.id.pet_card_name).text = getString(R.string.pet_today_label, petLabel)
        val openChores = if (board.ready) board.chores.filter { !it.done } else emptyList()
        val today = HouseholdRepository.todayKey()
        val nextAppointment = if (household.hasPet && board.ready) {
            board.appointments.firstOrNull { appointmentDateKey(it) >= today } ?: board.appointments.lastOrNull()
        } else null
        val toDo = openChores.size + if (nextAppointment != null) 1 else 0
        val total = if (board.ready) board.chores.size + if (nextAppointment != null) 1 else 0 else 0
        val done = if (board.ready) board.chores.count { it.done } else 0
        findViewById<TextView>(R.id.today_count).text = when {
            board.ready -> getString(R.string.today_to_do, toDo)
            else -> getString(R.string.expense_balance_unknown)
        }
        findViewById<TextView>(R.id.today_detail).text = when {
            !board.ready && board.error != null -> getString(board.error!!)
            !board.ready -> getString(R.string.list_loading)
            toDo == 0 -> getString(R.string.today_all_done)
            nextAppointment != null && openChores.isNotEmpty() -> getString(
                R.string.today_and_visit,
                resources.getQuantityString(R.plurals.today_chore_count, openChores.size, openChores.size),
                nextAppointment.title
            )
            openChores.isNotEmpty() -> resources.getQuantityString(
                R.plurals.today_chore_count,
                openChores.size,
                openChores.size
            )
            else -> nextAppointment?.title.orEmpty()
        }
        findViewById<TextView>(R.id.today_progress).text = when {
            !board.ready -> getString(R.string.expense_balance_unknown)
            total == 0 -> "0"
            else -> getString(R.string.today_progress, done, total)
        }
        bindUpNext(openChores, nextAppointment)

        bindPetStatus(
            findViewById(R.id.pet_walked_status),
            R.string.pet_walked,
            board.ready && (board.pet.checked(HouseholdRepository.PET_MORNING_WALK) ||
                board.pet.checked(HouseholdRepository.PET_NIGHT_WALK))
        )
        bindPetStatus(
            findViewById(R.id.pet_fed_status),
            R.string.pet_fed,
            board.ready && (board.pet.checked(HouseholdRepository.PET_BREAKFAST) ||
                board.pet.checked(HouseholdRepository.PET_DINNER))
        )
    }

    private fun bindUpNext(openChores: List<ChoreItem>, appointment: AppointmentItem?) {
        val rows = buildList {
            val chores = openChores.toMutableList()
            repeat(minOf(2, chores.size)) { add(choreRow(chores.removeAt(0))) }
            if (appointment != null) {
                val whenText = appointment.date.ifBlank { appointment.time }
                add(UpNext(appointment.title, whenText, R.drawable.ic_pet))
            }
            while (size < 3 && chores.isNotEmpty()) add(choreRow(chores.removeAt(0)))
            if (isEmpty()) {
                val message = when {
                    !board.ready && board.error != null -> getString(board.error!!)
                    !board.ready -> getString(R.string.list_loading)
                    else -> getString(R.string.event_no_chores)
                }
                add(UpNext(message, "", 0))
            }
        }.take(3)
        val slots = listOf(
            UpNextSlot(R.id.event_row_one, R.id.event_one, R.id.event_one_meta, R.id.event_one_icon, R.id.event_divider_one),
            UpNextSlot(R.id.event_row_two, R.id.event_two, R.id.event_two_meta, R.id.event_two_icon, R.id.event_divider_two),
            UpNextSlot(R.id.event_row_three, R.id.event_three, R.id.event_three_meta, R.id.event_three_icon, R.id.event_divider_three)
        )
        slots.forEachIndexed { index, slot ->
            val item = rows.getOrNull(index)
            findViewById<View>(slot.row).visibility = if (item == null) View.GONE else View.VISIBLE
            if (item == null) return@forEachIndexed
            findViewById<TextView>(slot.title).text = item.title
            findViewById<TextView>(slot.meta).apply {
                text = item.meta
                visibility = if (item.meta.isBlank()) View.GONE else View.VISIBLE
            }
            findViewById<ImageView>(slot.icon).apply {
                if (item.icon == 0) {
                    visibility = View.GONE
                } else {
                    visibility = View.VISIBLE
                    setImageResource(item.icon)
                }
            }
            findViewById<View>(slot.divider).visibility =
                if (index < rows.lastIndex) View.VISIBLE else View.GONE
        }
    }

    private fun choreRow(chore: ChoreItem): UpNext {
        val person = chore.assignee.substringAfter("Assigned to ", chore.assignee).trim()
        return UpNext(chore.title, person, R.drawable.ic_chores)
    }

    private fun showActiveHousehold() {
        findViewById<TextView>(R.id.dashboard_household_name).text = store.currentHousehold().name
    }

    private fun bindPetStatus(view: TextView, label: Int, done: Boolean) {
        val name = getString(label)
        view.text = if (done) name else getString(R.string.pet_task_pending, name)
        view.setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (done) R.drawable.ic_status_done else R.drawable.ic_status_open,
            0,
            0,
            0
        )
    }
}

private data class UpNext(val title: String, val meta: String, val icon: Int)

private data class UpNextSlot(
    val row: Int,
    val title: Int,
    val meta: Int,
    val icon: Int,
    val divider: Int
)
