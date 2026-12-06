package ca.gbc.comp3074.morgan_ben.group_project

import android.content.Intent
import android.os.Bundle
import android.view.View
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
        val systemBarColor = getColor(R.color.dashboard_cream)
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
        findViewById<TextView>(R.id.dashboard_expense_label).setText(R.string.expense_loading)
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
                findViewById<TextView>(R.id.dashboard_expense_label).setText(when {
                    balance > 0 -> R.string.expense_net_owe
                    balance < 0 -> R.string.expense_net_owed
                    else -> R.string.expense_net_zero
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
        findViewById<TextView>(R.id.dashboard_expense_label).setText(R.string.expense_load_failed)
        showDashboardRetry()
    }

    private fun showDashboardRetry() {
        val boardFailed = membershipReady && board.matchesChoreHousehold &&
            board.error != null && !board.loading && !board.saving
        findViewById<View>(R.id.dashboard_expense_retry).visibility =
            if (membershipFailed || expenseFailed || boardFailed) View.VISIBLE else View.GONE
    }

    private fun bindDashboard() {
        findViewById<TextView>(R.id.events_day).text = HouseholdRepository.todayHeader()
        findViewById<TextView>(R.id.events_date).text = HouseholdRepository.todayBadge()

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
            visibility = if (neededGroceries.size > 1) {
                View.VISIBLE
            } else View.GONE
            text = neededGroceries.getOrNull(1)?.let { getString(R.string.notice_need_item, it) }
        }

        val household = store.currentHousehold()
        val openChores = if (boardReady) sortedChores(board.chores.filter { !it.done }).map {
            val details = listOf(it.assigneeName(household.members), it.dueText())
                .filter { part -> part.isNotBlank() }.joinToString(" · ")
            listOf(it.title, details).filter { part -> part.isNotBlank() }.joinToString("\n")
        } else emptyList()
        val nextAppointment = if (household.hasPet && boardReady) board.appointments.firstOrNull() else null
        findViewById<TextView>(R.id.event_one).text = when {
            !boardReady -> boardStatus
            else -> openChores.getOrNull(0) ?: getString(R.string.event_no_chores)
        }
        findViewById<TextView>(R.id.event_two).apply {
            visibility = if (openChores.size > 1) View.VISIBLE else View.GONE
            text = openChores.getOrNull(1)
        }
        findViewById<TextView>(R.id.event_three).apply {
            visibility = if (nextAppointment != null) View.VISIBLE else View.GONE
            text = nextAppointment?.let {
                listOf(it.title, it.date, it.time).filter { part -> part.isNotBlank() }.joinToString(", ")
            }
        }

        bindPetStatus(
            findViewById(R.id.pet_walked_status),
            if (boardReady) board.pet.checked(HouseholdRepository.PET_MORNING_WALK) ||
                board.pet.checked(HouseholdRepository.PET_NIGHT_WALK) else null,
            unavailable
        )
        bindPetStatus(
            findViewById(R.id.pet_fed_status),
            if (boardReady) board.pet.checked(HouseholdRepository.PET_BREAKFAST) ||
                board.pet.checked(HouseholdRepository.PET_DINNER) else null,
            unavailable
        )
    }

    private fun showActiveHousehold() {
        findViewById<TextView>(R.id.dashboard_household_name).text = store.currentHousehold().name
    }

    private fun bindPetStatus(view: TextView, done: Boolean?, unavailable: Boolean) {
        view.setText(when {
            done == true -> R.string.pet_done
            done == false -> R.string.pet_not_yet
            unavailable -> R.string.dashboard_unavailable
            else -> R.string.dashboard_loading
        })
        view.setCompoundDrawablesRelativeWithIntrinsicBounds(
            0,
            0,
            if (done == true) R.drawable.ic_check else 0,
            0
        )
    }
}
