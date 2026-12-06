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
    private var dashboardRequest = 0
    private var membershipReady = false
    private var membershipFailed = false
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
            refreshDashboard()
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
        refreshDashboard()
    }

    override fun onPause() {
        dashboardRequest++
        membershipReady = false
        super.onPause()
    }

    private fun refreshDashboard() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val householdId = HouseholdSession.current()?.active?.id ?: return
        val version = HouseholdSession.generation
        val ticket = ++dashboardRequest
        membershipReady = false
        membershipFailed = false
        findViewById<TextView>(R.id.dashboard_expense_label).setText(R.string.expense_net_zero)
        findViewById<TextView>(R.id.dashboard_expense_caption).setText(R.string.expense_loading)
        findViewById<TextView>(R.id.dashboard_expense_balance).setText(R.string.expense_balance_unknown)
        expenseFailed = false
        bindDashboard()
        FirestoreHouseholds(uid).load().addOnCompleteListener(this) { membership ->
            if (!currentRequest(ticket, uid, version, householdId)) return@addOnCompleteListener
            if (!membership.isSuccessful) {
                membershipFailed = true
                expenseFailed = true
                showExpenseError()
                bindDashboard()
                return@addOnCompleteListener
            }
            HouseholdSession.accept(uid, version, membership.result)
            if (!requireHousehold()) return@addOnCompleteListener
            membershipReady = true
            bindHouseholdChrome(store)
            val activeId = store.currentHousehold().id
            board.refresh(pet = store.currentHousehold().hasPet, membershipResolved = true)
            FirestoreExpenses(activeId, uid).load().addOnCompleteListener(this) expensesLoaded@ { expenses ->
                if (!currentRequest(ticket, uid, version, activeId)) return@expensesLoaded
                if (!expenses.isSuccessful) {
                    expenseFailed = true
                    showExpenseError()
                    return@expensesLoaded
                }
                expenseFailed = false
                showDashboardRetry()
                val balance = expenseDebts(uid, expenses.result).values.sum()
                findViewById<TextView>(R.id.dashboard_expense_label).setText(R.string.expense_net_zero)
                findViewById<TextView>(R.id.dashboard_expense_caption).setText(when {
                    balance > 0 -> R.string.expense_you_owe_short
                    balance < 0 -> R.string.expense_owed_short
                    else -> R.string.expense_settled_line
                })
                findViewById<TextView>(R.id.dashboard_expense_balance).text = expenseMoney(abs(balance))
            }
        }
    }

    private fun currentRequest(ticket: Int, uid: String, version: Int, householdId: String): Boolean {
        if (ticket != dashboardRequest) return false
        if (HouseholdSession.isCurrent(uid, version) &&
            HouseholdSession.current()?.active?.id == householdId) return true
        if (requireHousehold()) refreshDashboard()
        return false
    }

    private fun showExpenseError() {
        findViewById<TextView>(R.id.dashboard_expense_label).setText(R.string.expense_net_zero)
        findViewById<TextView>(R.id.dashboard_expense_caption).setText(R.string.expense_load_failed)
        showDashboardRetry()
    }

    private fun showDashboardRetry() {
        val boardFailed = membershipReady && board.matchesChoreHousehold &&
            board.error != null && !board.loading && !board.saving
        findViewById<View>(R.id.dashboard_expense_retry).visibility =
            if (membershipFailed || expenseFailed || boardFailed) View.VISIBLE else View.GONE
    }

    private fun bindDashboard() {
        findViewById<TextView>(R.id.events_day).text = HouseholdRepository.todayPretty()
        findViewById<TextView>(R.id.events_date).visibility = View.GONE

        showDashboardRetry()
        showActiveHousehold()
        val boardCurrent = membershipReady && board.matchesChoreHousehold
        val boardReady = boardCurrent && board.ready && !board.loading && board.error == null
        val unavailable = membershipFailed || (boardCurrent && !board.loading && board.error != null)
        val boardStatus = getString(if (unavailable) R.string.list_load_failed else R.string.list_loading)
        val groceries = if (boardReady) board.groceries else emptyList()
        val neededGroceries = groceries.filter { !it.checked }.map { it.name }
        findViewById<TextView>(R.id.notice_one).text = when {
            !boardReady -> boardStatus
            groceries.isEmpty() -> getString(R.string.dashboard_no_groceries)
            neededGroceries.isEmpty() -> getString(R.string.notice_all_caught_up)
            else -> getString(R.string.notice_need_item, neededGroceries[0])
        }
        findViewById<TextView>(R.id.notice_two).apply {
            visibility = if (boardReady && neededGroceries.size > 1) {
                View.VISIBLE
            } else View.GONE
            text = neededGroceries.getOrNull(1)?.let { getString(R.string.notice_need_item, it) }
        }

        val household = store.currentHousehold()
        val petLabel = household.petName.ifBlank { getString(R.string.nav_pets) }
        findViewById<TextView>(R.id.pet_card_name).text = getString(R.string.pet_today_label, petLabel)
        val openChores = if (boardReady) sortedChores(board.chores.filter { !it.done }) else emptyList()
        val today = HouseholdRepository.todayKey()
        val nextAppointment = if (household.hasPet && boardReady) {
            board.appointments.firstOrNull { appointmentDateKey(it) >= today }
        } else null
        val toDo = openChores.size + if (nextAppointment != null) 1 else 0
        val total = if (boardReady) board.chores.size + if (nextAppointment != null) 1 else 0 else 0
        val done = if (boardReady) board.chores.count { it.done } else 0
        findViewById<TextView>(R.id.today_count).text = when {
            boardReady -> getString(R.string.today_to_do, toDo)
            else -> getString(R.string.expense_balance_unknown)
        }
        findViewById<TextView>(R.id.today_detail).text = when {
            !boardReady -> boardStatus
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
            !boardReady -> getString(R.string.expense_balance_unknown)
            total == 0 -> "0"
            else -> getString(R.string.today_progress, done, total)
        }
        bindUpNext(openChores, nextAppointment, if (boardReady) null else boardStatus)

        bindPetStatus(
            findViewById(R.id.pet_walked_status),
            R.string.pet_walked,
            if (boardReady) board.pet.checked(HouseholdRepository.PET_MORNING_WALK) ||
                board.pet.checked(HouseholdRepository.PET_NIGHT_WALK) else null,
            unavailable
        )
        bindPetStatus(
            findViewById(R.id.pet_fed_status),
            R.string.pet_fed,
            if (boardReady) board.pet.checked(HouseholdRepository.PET_BREAKFAST) ||
                board.pet.checked(HouseholdRepository.PET_DINNER) else null,
            unavailable
        )
    }

    private fun bindUpNext(openChores: List<ChoreItem>, appointment: AppointmentItem?, status: String?) {
        val rows = buildList {
            val chores = openChores.toMutableList()
            repeat(minOf(2, chores.size)) { add(choreRow(chores.removeAt(0))) }
            if (appointment != null) {
                val whenText = listOf(appointment.date, appointment.time).filter { it.isNotBlank() }.joinToString(" · ")
                add(UpNext(appointment.title, whenText, R.drawable.ic_pet))
            }
            while (size < 3 && chores.isNotEmpty()) add(choreRow(chores.removeAt(0)))
            if (isEmpty()) {
                val message = status ?: getString(R.string.event_no_chores)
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
        val name = chore.assigneeName(store.currentHousehold().members)
        val details = listOf(name, chore.dueText()).filter { it.isNotBlank() }.joinToString(" · ")
        return UpNext(chore.title, details, R.drawable.ic_chores)
    }

    private fun showActiveHousehold() {
        findViewById<TextView>(R.id.dashboard_household_name).text = store.currentHousehold().name
    }

    private fun bindPetStatus(view: TextView, label: Int, done: Boolean?, unavailable: Boolean) {
        val name = getString(label)
        view.text = when {
            done == true -> name
            done == false -> getString(R.string.pet_task_pending, name)
            unavailable -> getString(R.string.dashboard_unavailable)
            else -> getString(R.string.dashboard_loading)
        }
        view.setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (done == true) R.drawable.ic_status_done else R.drawable.ic_status_open,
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
