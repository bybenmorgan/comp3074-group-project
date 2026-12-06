package ca.gbc.comp3074.morgan_ben.group_project

import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestoreException

class HouseholdViewModel : ViewModel() {
    private val uid = FirebaseAuth.getInstance().currentUser!!.uid
    private val version: Int
    private val store = FirestoreHouseholds(uid)
    val changed = MutableLiveData(0)
    var busy = false
        private set
    var resolved = false
        private set
    var refreshRequired = false
        private set
    var error: Int? = null
        private set
    var profileName: String? = null
    var savedProfileName: String? = null
        private set
    var savingProfile = false
        private set

    init {
        HouseholdSession.current()
        version = HouseholdSession.generation
    }

    fun load() {
        if (busy || !HouseholdSession.isCurrent(uid, version)) return
        busy = true
        error = null
        notifyUi()
        store.load().addOnCompleteListener { task ->
            if (!HouseholdSession.isCurrent(uid, version)) return@addOnCompleteListener
            busy = false
            if (task.isSuccessful) {
                HouseholdSession.accept(uid, version, task.result)
                if (profileName == null) profileName = task.result.displayName.orEmpty()
                resolved = true
                refreshRequired = false
            } else {
                error = if (refreshRequired) R.string.household_saved_refresh else requestError(task.exception)
            }
            notifyUi()
        }
    }

    fun create(name: String, hasPet: Boolean = false, petName: String = "") {
        if (!validHouseholdName(name)) return fail(R.string.household_name_invalid)
        if (petName.length > 80) return fail(R.string.household_pet_name_invalid)
        write { store.create(name, hasPet, petName) }
    }

    fun join(code: String) {
        val invite = code.trim()
        if (!validInviteCode(invite)) return fail(R.string.household_code_invalid)
        val membership = HouseholdSession.current()
        val existing = membership?.households?.firstOrNull { it.id == invite }
        if (existing != null) {
            if (existing.id != membership.activeId) select(existing.id)
            return
        }
        write(joining = true) { store.join(invite) }
    }

    fun select(id: String) = write { store.select(id) }
    fun leave(id: String) = write { store.leave(id) }
    fun saveProfile(name: String) {
        val normalized = normalizedDisplayName(name) ?: return fail(R.string.profile_name_invalid)
        write(savedName = normalized) { store.saveProfile(normalized) }
    }

    fun rename(household: Household, name: String) {
        val normalized = normalizedHouseholdName(name) ?: return fail(R.string.household_name_invalid)
        write { store.rename(household.id, normalized) }
    }

    fun pet(household: Household, hasPet: Boolean, name: String) {
        if (name.length > 80) return fail(R.string.household_pet_name_invalid)
        write { store.updatePet(household.id, hasPet, name) }
    }

    private fun write(joining: Boolean = false, savedName: String? = null, action: () -> Task<Unit>) {
        if (busy || !resolved || refreshRequired || !HouseholdSession.isCurrent(uid, version)) return
        busy = true
        savingProfile = savedName != null
        error = null
        notifyUi()
        val task = try {
            action()
        } catch (exception: Exception) {
            busy = false
            savingProfile = false
            error = if (savedName != null) R.string.profile_save_failed else requestError(exception)
            notifyUi()
            return
        }
        task.addOnCompleteListener { task ->
            if (!HouseholdSession.isCurrent(uid, version)) return@addOnCompleteListener
            busy = false
            savingProfile = false
            if (task.isSuccessful) {
                if (savedName != null) {
                    profileName = savedName
                    savedProfileName = savedName
                }
                refreshRequired = true
                HouseholdSession.invalidateMembership()
                load()
            } else {
                val code = (task.exception as? FirebaseFirestoreException)?.code
                error = if (savedName != null) R.string.profile_save_failed else if (joining && code in listOf(
                        FirebaseFirestoreException.Code.NOT_FOUND,
                        FirebaseFirestoreException.Code.PERMISSION_DENIED
                    )) R.string.household_code_not_found else requestError(task.exception)
                notifyUi()
            }
        }
    }

    private fun fail(message: Int) {
        error = message
        notifyUi()
    }

    private fun requestError(exception: Exception?): Int = when ((exception as? FirebaseFirestoreException)?.code) {
        FirebaseFirestoreException.Code.UNAVAILABLE, FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
            R.string.household_network_error
        FirebaseFirestoreException.Code.PERMISSION_DENIED -> R.string.household_permission_error
        FirebaseFirestoreException.Code.FAILED_PRECONDITION -> R.string.household_setup_error
        else -> R.string.household_request_error
    }

    private fun notifyUi() { changed.value = (changed.value ?: 0) + 1 }
}
