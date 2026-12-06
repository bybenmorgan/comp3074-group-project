package ca.gbc.comp3074.morgan_ben.group_project

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton

fun AppCompatActivity.bindHouseholdChrome(store: HouseholdRepository) {
    bindHomeButton()
    bindBottomNav()
    findViewById<View>(R.id.open_settings)?.setOnClickListener {
        if (this !is SettingsActivity) {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }
    val hasPet = store.currentHousehold().hasPet
    findViewById<View>(R.id.nav_pet)?.visibility = if (hasPet) View.VISIBLE else View.GONE
    findViewById<View>(R.id.feature_pet_care)?.visibility =
        if (hasPet) View.VISIBLE else View.GONE
    findViewById<View>(R.id.pet_status_card)?.visibility =
        if (hasPet) View.VISIBLE else View.GONE
}

private fun AppCompatActivity.bindBottomNav() {
    val selected = when (this) {
        is ChoresActivity -> R.id.feature_chores
        is GroceriesActivity -> R.id.feature_groceries
        is PetActivity -> R.id.feature_pet_care
        is ExpensesActivity -> R.id.feature_expenses
        is MainActivity -> R.id.feature_dashboard
        else -> return
    }
    listOf(
        Triple(R.id.feature_dashboard, R.id.nav_label_home, R.color.nav_home),
        Triple(R.id.feature_chores, R.id.nav_label_chores, R.color.nav_chores),
        Triple(R.id.feature_groceries, R.id.nav_label_groceries, R.color.nav_groceries),
        Triple(R.id.feature_pet_care, R.id.nav_label_pets, R.color.nav_pets),
        Triple(R.id.feature_expenses, R.id.nav_label_budget, R.color.nav_budget)
    ).forEach { (buttonId, labelId, tint) ->
        val on = buttonId == selected
        findViewById<MaterialButton>(buttonId)?.apply {
            backgroundTintList = ColorStateList.valueOf(getColor(if (on) R.color.nav_selected else tint))
            strokeWidth = if (on) (resources.displayMetrics.density * 1.25f).toInt().coerceAtLeast(1) else 0
            strokeColor = ColorStateList.valueOf(getColor(R.color.nav_pill_stroke))
        }
        findViewById<TextView>(labelId)?.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
    }
}

fun AppCompatActivity.bindHomeButton() {
    val goHome = View.OnClickListener { openDashboard() }
    findViewById<View>(R.id.open_home)?.let { title ->
        val enabled = this !is MainActivity
        title.isClickable = enabled
        title.isFocusable = enabled
        title.contentDescription = if (enabled) getString(R.string.open_home) else null
        title.setOnClickListener(if (enabled) goHome else null)
    }
    if (this is MainActivity) return
    findViewById<View>(R.id.feature_dashboard)?.let { button ->
        button.isClickable = true
        button.isFocusable = true
        button.setOnClickListener(goHome)
    }
}

internal fun AppCompatActivity.openDashboard() {
    if (this is MainActivity || !requireHousehold()) return
    startActivity(Intent(this, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    })
}
