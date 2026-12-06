package ca.gbc.comp3074.morgan_ben.group_project

import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth

class HouseholdBoardViewModel : ViewModel() {
    val changed = MutableLiveData(0)
    var chores = emptyList<ChoreItem>()
        private set
    var groceries = emptyList<GroceryItem>()
        private set
    var appointments = emptyList<AppointmentItem>()
        private set
    var pet = PetCareState()
        private set
    var petHistory = emptyList<PetActivityRecord>()
        private set
    var loading = false
        private set
    var saving = false
        private set
    var error: Int? = null
        private set
    var ready = false
        private set
    var choreDialogOpen = false
    var choreTitle = ""
    var choreAssigneeUid: String? = null
    var choreDueDateMillis: Long? = null
    var choreRepeat = "none"

    val matchesChoreHousehold: Boolean get() = current()

    private var uid = ""
    private var householdId = ""
    private var version = -1
    private var request = 0
    private var pending: Pending? = null
    private var includeChores = true
    private var includeGroceries = true
    private var includePet = true

    private sealed class Pending {
        data class AddChore(val item: ChoreItem) : Pending()
        data class ChoreDone(val id: String, val done: Boolean, val occurrence: Long) : Pending()
        data class AddGrocery(val item: GroceryItem) : Pending()
        data class GroceryChecked(val id: String, val checked: Boolean) : Pending()
        data class RenameGrocery(val id: String, val name: String) : Pending()
        data class DeleteGroceries(val ids: List<String>) : Pending()
        data class PetTask(val operationId: String, val day: String, val key: String, val checked: Boolean) : Pending()
        data class AddAppointment(val item: AppointmentItem) : Pending()
    }

    private fun current(): Boolean = HouseholdSession.isCurrent(uid, version) &&
        HouseholdSession.current()?.active?.id == householdId

    val canEdit: Boolean
        get() = ready && !loading && !saving && pending == null && current()

    val failedSave: Boolean
        get() = pending != null && !saving && !loading

    fun refresh(
        chores: Boolean = true,
        groceries: Boolean = true,
        pet: Boolean = true,
        membershipResolved: Boolean = false
    ) {
        val account = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val home = HouseholdSession.current()?.active ?: return
        includeChores = chores
        includeGroceries = groceries
        includePet = pet
        if (uid != account || householdId != home.id || version != HouseholdSession.generation) {
            uid = account
            householdId = home.id
            version = HouseholdSession.generation
            request++
            saving = false
            pending = null
            this.chores = emptyList()
            clearChoreDraft()
            this.groceries = emptyList()
            appointments = emptyList()
            this.pet = PetCareState()
            petHistory = emptyList()
            ready = false
        } else if (saving) return
        val ticket = ++request
        loading = true
        error = null
        notifyUi()
        val membership = if (includeChores && !membershipResolved) FirestoreHouseholds(uid).load() else null
        val loaded = FirestoreHouseholdBoard(householdId, uid)
            .load(includeChores, includeGroceries, includePet)
        Tasks.whenAll(listOfNotNull(membership, loaded))
            .addOnCompleteListener { task ->
                if (ticket != request || !current()) return@addOnCompleteListener
                loading = false
                if (task.isSuccessful) {
                    membership?.let { HouseholdSession.accept(uid, version, it.result) }
                    if (!current()) {
                        this.chores = emptyList()
                        ready = false
                        notifyUi()
                        if (HouseholdSession.current()?.active != null) refresh(includeChores, includeGroceries, includePet)
                        return@addOnCompleteListener
                    }
                    applyLoaded(loaded.result)
                    ready = true
                    error = if (pending != null) R.string.list_save_failed else null
                } else error = R.string.list_load_failed
                notifyUi()
            }
    }

    fun addChore(title: String, assigneeUid: String?, dueDateMillis: Long?, repeat: String) {
        if (!canEdit || chores.size >= MAX_HOUSEHOLD_LIST) return
        val member = HouseholdSession.current()?.active?.members?.firstOrNull { it.uid == assigneeUid }
        if (!validListText(title.trim(), 120) || member == null ||
            !validChoreDate(dueDateMillis) || !validChoreRepeat(repeat)) {
            failSave()
            return
        }
        pending = Pending.AddChore(ChoreItem(newId(), title.trim(), member.name, "", false,
            assigneeUid = member.uid, dueDateMillis = dueDateMillis, repeat = repeat))
        choreDialogOpen = false
        commit()
    }

    fun setChoreDone(id: String, done: Boolean, occurrence: Long) {
        if (!canEdit || chores.none { it.id == id && it.occurrence == occurrence }) return
        pending = Pending.ChoreDone(id, done, occurrence)
        commit()
    }

    fun addGrocery(name: String) {
        if (!canEdit || groceries.size >= MAX_HOUSEHOLD_LIST) return
        if (!validListText(name, 120)) {
            failSave()
            return
        }
        pending = Pending.AddGrocery(GroceryItem(newId(), name.trim(), false))
        commit()
    }

    fun setGroceryChecked(id: String, checked: Boolean) {
        if (!canEdit || groceries.none { it.id == id }) return
        pending = Pending.GroceryChecked(id, checked)
        commit()
    }

    fun renameGrocery(id: String, name: String) {
        if (!canEdit || groceries.none { it.id == id }) return
        if (!validListText(name, 120)) {
            failSave()
            return
        }
        pending = Pending.RenameGrocery(id, name.trim())
        commit()
    }

    fun deleteGrocery(id: String) {
        if (!canEdit || groceries.none { it.id == id }) return
        pending = Pending.DeleteGroceries(listOf(id))
        commit()
    }

    fun clearCheckedGroceries() {
        if (!canEdit) return
        val ids = groceries.filter { it.checked }.map { it.id }
        if (ids.isEmpty()) return
        pending = Pending.DeleteGroceries(ids)
        commit()
    }

    fun setPetTask(key: String, checked: Boolean) {
        if (!canEdit || !validPetTask(key)) return
        if (pet.day != HouseholdRepository.todayKey()) {
            refresh(includeChores, includeGroceries, includePet)
            return
        }
        pending = Pending.PetTask(newId(), pet.day, key, checked)
        commit()
    }

    fun addAppointment(title: String, date: String, time: String, dateKey: String, timeKey: String) {
        if (!canEdit || appointments.size >= MAX_HOUSEHOLD_LIST) return
        if (!validListText(title, 120) || date.length > 40 || time.length > 40 ||
            !validDateKey(dateKey) || !validTimeKey(timeKey)
        ) {
            failSave()
            return
        }
        pending = Pending.AddAppointment(
            AppointmentItem(newId(), title.trim(), date, time, dateKey = dateKey, timeKey = timeKey)
        )
        commit()
    }

    fun retry() {
        if (pending != null && ready) commit() else refresh(includeChores, includeGroceries, includePet)
    }

    fun discardFailedSave() {
        if (!failedSave) return
        if (pending is Pending.AddChore) choreDialogOpen = true
        pending = null
        refresh(includeChores, includeGroceries, includePet)
    }

    override fun onCleared() {
        request++
    }

    private fun applyLoaded(board: HouseholdBoard) {
        if (includeChores) chores = board.chores
        if (includeGroceries) groceries = board.groceries
        if (includePet) {
            appointments = board.appointments
            pet = board.pet
            petHistory = board.petHistory
        }
    }

    private fun newId(): String = FirestoreHouseholdBoard(householdId, uid).newId()

    private fun commit() {
        val change = pending ?: return
        if (saving || !ready || !current()) return
        val remote = FirestoreHouseholdBoard(householdId, uid)
        val ticket = request
        saving = true
        error = null
        notifyUi()
        val task = try {
            change.task(remote)
        } catch (exception: Exception) {
            saving = false
            error = R.string.list_save_failed
            notifyUi()
            return
        }
        task.addOnCompleteListener { result ->
            if (ticket != request || !current()) return@addOnCompleteListener
            saving = false
            if (result.isSuccessful) {
                if (change is Pending.AddChore) clearChoreDraft()
                pending = null
                refresh(includeChores, includeGroceries, includePet)
            } else {
                error = R.string.list_save_failed
                notifyUi()
            }
        }
    }

    private fun Pending.task(remote: FirestoreHouseholdBoard): Task<Unit> = when (this) {
        is Pending.AddChore -> remote.addChore(item)
        is Pending.ChoreDone -> remote.setChoreDone(id, done, occurrence)
        is Pending.AddGrocery -> remote.addGrocery(item)
        is Pending.GroceryChecked -> remote.setGroceryChecked(id, checked)
        is Pending.RenameGrocery -> remote.renameGrocery(id, name)
        is Pending.DeleteGroceries -> remote.deleteGroceries(ids)
        is Pending.PetTask -> remote.setPetTask(operationId, day, key, checked)
        is Pending.AddAppointment -> remote.addAppointment(item)
    }

    private fun failSave() {
        error = R.string.list_save_failed
        notifyUi()
    }

    private fun clearChoreDraft() {
        choreDialogOpen = false
        choreTitle = ""
        choreAssigneeUid = null
        choreDueDateMillis = null
        choreRepeat = "none"
    }

    private fun notifyUi() {
        changed.value = (changed.value ?: 0) + 1
    }
}
