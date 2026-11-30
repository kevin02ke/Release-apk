package com.example.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.dpc.DpcController
import com.example.dpc.OfflineAutoLockEngine
import com.example.model.DpcStoreSnapshot
import com.example.model.LockState
import com.example.network.PortalApiClient
import com.example.storage.DirectBootSecureStore
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

data class AgentUiFeedback(
  val isBusy: Boolean = false,
  val statusBanner: String? = null,
  val errorBanner: String? = null,
  val isDeviceOwnerActive: Boolean = false,
  val remainingAutoLockMs: Long = Long.MAX_VALUE,
  val clockRollbackDetected: Boolean = false,
  val fcmStatusDetail: String? = null,
  val authEmail: String? = null,
  val authUid: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

  private val store = DirectBootSecureStore.getInstance(application)
  val storeState: StateFlow<DpcStoreSnapshot> = store.state

  private val _uiFeedback =
    MutableStateFlow(
      AgentUiFeedback(
        isDeviceOwnerActive = DpcController.isDeviceOwnerActive(application),
        authEmail = runCatching { Firebase.auth.currentUser?.email }.getOrNull(),
        authUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull(),
      )
    )
  val uiFeedback: StateFlow<AgentUiFeedback> = _uiFeedback.asStateFlow()
  private var deviceDocListener: ListenerRegistration? = null
  private val authUidFlow = MutableStateFlow(runCatching { Firebase.auth.currentUser?.uid.orEmpty() }.getOrDefault(""))
  private val authListener =
    FirebaseAuth.AuthStateListener { auth ->
      val user = auth.currentUser
      authUidFlow.value = user?.uid.orEmpty()
      _uiFeedback.update { it.copy(authEmail = user?.email, authUid = user?.uid) }
    }

  init {
    runCatching { Firebase.auth.addAuthStateListener(authListener) }
    refreshFcmTokenIfNeeded()
    observeEnrolledDeviceInFirestore()
    startCountdownTicker()
  }

  private fun observeEnrolledDeviceInFirestore() {
    viewModelScope.launch {
      combine(
        store.state.map { snap ->
          if (snap.lockState == LockState.UNPAIRED || snap.lockState == LockState.RELEASED) {
            ""
          } else {
            snap.enrollment?.deviceId.orEmpty()
          }
        }.distinctUntilChanged(),
        authUidFlow,
      ) { deviceId, uid -> deviceId to uid }
        .collect { (deviceId, _) ->
          deviceDocListener?.remove()
          deviceDocListener = null
          if (deviceId.isNotBlank()) {
            runCatching {
              val dbId = getApplication<Application>().getString(R.string.portal_firestore_database_id)
              val docRef =
                FirebaseFirestore.getInstance(dbId).collection("devices").document(deviceId)
              deviceDocListener =
                docRef.addSnapshotListener { snapshot, _ ->
                  if (snapshot != null && snapshot.exists()) {
                    val pendingRaw = snapshot.get("pendingCommand") as? Map<*, *>
                    if (pendingRaw != null) {
                      val stringMap =
                        pendingRaw.entries
                          .mapNotNull { (k, v) ->
                            val ks = k?.toString() ?: return@mapNotNull null
                            val vs = v?.toString() ?: return@mapNotNull null
                            ks to vs
                          }
                          .toMap()
                      if (stringMap.containsKey("encrypted_payload")) {
                        val ok =
                          com.example.dpc.CommandDispatcher.dispatchEncryptedPayload(
                            context = getApplication(),
                            data = stringMap,
                            source = "FIRESTORE_PUSH",
                          )
                        if (ok) {
                          docRef.update("pendingCommand", FieldValue.delete())
                        }
                      }
                    }
                  }
                }
            }
          }
        }
    }
  }

  fun onGoogleSignedIn(email: String?, uid: String?) {
    authUidFlow.value = uid.orEmpty()
    _uiFeedback.update {
      it.copy(
        authEmail = email,
        authUid = uid,
        statusBanner = "Signed in as ${email ?: uid ?: "Google User"}. Testing sync...",
        errorBanner = null,
      )
    }
    store.appendAuditLog("AUTH_SIGN_IN", "Signed in with Google (${email ?: uid.orEmpty()})", verified = true)
    val snap = store.currentSnapshot()
    if (snap.enrollment != null && snap.lockState != LockState.UNPAIRED && snap.lockState != LockState.RELEASED) {
      DpcController.triggerImmediateCheckIn(getApplication())
    }
  }

  fun onGoogleAuthError(message: String) {
    _uiFeedback.update { it.copy(errorBanner = message) }
  }

  fun detachFirestoreListenerBeforeSignOut() {
    deviceDocListener?.remove()
    deviceDocListener = null
  }

  fun onGoogleSignedOut() {
    authUidFlow.value = ""
    _uiFeedback.update {
      it.copy(
        authEmail = null,
        authUid = null,
        statusBanner = "Signed out of Google account.",
        errorBanner = null,
      )
    }
  }

  override fun onCleared() {
    runCatching { Firebase.auth.removeAuthStateListener(authListener) }
    deviceDocListener?.remove()
    deviceDocListener = null
    super.onCleared()
  }

  private fun startCountdownTicker() {
    viewModelScope.launch {
      var ticks = 0
      while (true) {
        val snap = store.currentSnapshot()
        val hasError = !_uiFeedback.value.fcmStatusDetail.isNullOrBlank()
        val retryIntervalTicks = if (hasError) 300 else 30
        if (snap.fcmToken.isBlank() && ticks > 0 && ticks % retryIntervalTicks == 0) {
          refreshFcmTokenIfNeeded()
        }
        val isEnrolled =
          snap.enrollment != null &&
            snap.lockState != LockState.UNPAIRED &&
            snap.lockState != LockState.RELEASED
        if (isEnrolled && snap.portalBaseUrl.isNotBlank() && (ticks == 1 || ticks % 12 == 0)) {
          DpcController.triggerImmediateCheckIn(getApplication())
        }
        ticks++
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val eval =
          OfflineAutoLockEngine.evaluateDeadline(
            lockState = snap.lockState,
            deadline = snap.deadline,
            nowWallMs = nowWall,
            nowElapsedMs = nowElapsed,
          )
        if (
          eval.shouldLock &&
            (snap.lockState == LockState.ACTIVE_UNLOCKED ||
              snap.lockState == LockState.OVERDUE_NOTICE)
        ) {
          DpcController.evaluateOfflineDeadlineAndEnforce(getApplication())
        }
        _uiFeedback.update {
          it.copy(
            isDeviceOwnerActive = DpcController.isDeviceOwnerActive(getApplication()),
            remainingAutoLockMs = eval.remainingMs,
            clockRollbackDetected = eval.clockRollbackDetected,
          )
        }
        delay(1_000L)
      }
    }
  }

  fun refreshFcmTokenIfNeeded() {
    runCatching {
      FirebaseMessaging.getInstance().token
        .addOnCompleteListener { task ->
          if (task.isSuccessful) {
            val token = task.result
            if (!token.isNullOrBlank()) {
              val snap = store.currentSnapshot()
              val changed = snap.fcmToken != token
              store.saveFcmToken(token)
              _uiFeedback.update { it.copy(fcmStatusDetail = null) }
              if (
                changed &&
                  snap.enrollment != null &&
                  snap.lockState != LockState.UNPAIRED &&
                  snap.lockState != LockState.RELEASED
              ) {
                DpcController.triggerImmediateCheckIn(getApplication())
              }
            }
          } else {
            val ex = task.exception
            val detail = formatExceptionChain(ex)
            store.appendAuditLog("FCM_TOKEN_ERROR", detail, verified = false)
            _uiFeedback.update { it.copy(fcmStatusDetail = detail) }
          }
        }
    }.onFailure { err ->
      val detail = formatExceptionChain(err)
      _uiFeedback.update { it.copy(fcmStatusDetail = detail) }
    }
  }

  private fun formatExceptionChain(t: Throwable?): String {
    if (t == null) return "Unknown FCM registration error"
    val parts = mutableListOf<String>()
    var cur: Throwable? = t
    var depth = 0
    while (cur != null && depth < 4) {
      val cls = cur.javaClass.simpleName
      val msg = cur.message?.trim().orEmpty()
      parts.add(if (msg.isNotEmpty()) "$cls: $msg" else cls)
      cur = cur.cause
      depth++
    }
    val raw = parts.joinToString(" -> ")
    return if (raw.contains("TOO_MANY_REGISTRATIONS", ignoreCase = true)) {
      "$raw\n\nCause: Google Play Services on this device/emulator reached its max FCM app registration limit. Clear Google Play Services storage/cache or uninstall unused apps, then tap Retry FCM."
    } else {
      raw
    }
  }

  fun enrollWithPairingToken(rawToken: String) {
    val trimmed = rawToken.trim()
    _uiFeedback.update { it.copy(isBusy = true, errorBanner = null, statusBanner = null) }
    viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
      val result =
        if (trimmed.startsWith("Z3X1:", ignoreCase = true)) {
          DpcController.enrollFromPairingToken(getApplication(), trimmed)
        } else {
          DpcController.enrollFromShortPairingCode(getApplication(), trimmed)
        }
      result
        .onSuccess { enrolled ->
          _uiFeedback.update {
            it.copy(
              isBusy = false,
              statusBanner = "Enrolled contract ${enrolled.contractId}",
              errorBanner = null,
            )
          }
        }
        .onFailure { err ->
          _uiFeedback.update {
            it.copy(
              isBusy = false,
              errorBanner = err.message ?: "Pairing verification failed",
            )
          }
        }
    }
  }

  fun updatePortalBaseUrl(url: String) {
    val clean = url.trim().trimEnd('/')
    if (clean.isNotEmpty() && !clean.startsWith("https://") && !clean.startsWith("http://")) {
      _uiFeedback.update { it.copy(errorBanner = "Portal URL must start with https:// or http://") }
      return
    }
    store.savePortalBaseUrl(clean)
    store.appendAuditLog("PORTAL_URL", if (clean.isBlank()) "Cleared Portal URL" else "Set Portal URL: $clean")
    _uiFeedback.update {
      it.copy(statusBanner = "Portal endpoint updated.", errorBanner = null)
    }
  }

  fun triggerImmediateCheckIn() {
    DpcController.triggerImmediateCheckIn(getApplication())
    _uiFeedback.update {
      it.copy(statusBanner = "Signed telemetry check-in queued.", errorBanner = null)
    }
  }

  fun verifyPaymentOnPortal(referenceOverride: String? = null) {
    val snap = store.currentSnapshot()
    val ref = referenceOverride?.trim()?.takeIf { it.isNotBlank() } ?: snap.enrollment?.contractId.orEmpty()
    val portalUrl = snap.portalBaseUrl
    if (portalUrl.isBlank()) {
      _uiFeedback.update {
        it.copy(errorBanner = "Portal URL is not configured. Set PORTAL_BASE_URL in Secrets or Portal Config.")
      }
      return
    }
    if (ref.isBlank()) {
      _uiFeedback.update { it.copy(errorBanner = "No contract reference available.") }
      return
    }

    viewModelScope.launch {
      _uiFeedback.update { it.copy(isBusy = true, errorBanner = null, statusBanner = null) }
      PortalApiClient.verifyPayHeroPayment(portalUrl, ref)
        .onSuccess { res ->
          store.appendAuditLog(
            "PAYHERO_VERIFY",
            "Ref=$ref -> ok=${res.ok}, paid=${res.paid}, state=${res.state}",
            res.paid,
          )
          when {
            !res.ok -> {
              _uiFeedback.update {
                it.copy(
                  isBusy = false,
                  errorBanner = "${res.state}: ${res.message}",
                )
              }
            }
            res.paid -> {
              val amountPart = res.amountKes?.let { " (KES ${"%.2f".format(it)})" }.orEmpty()
              val receiptPart = if (res.receipt.isNotBlank()) " Receipt: ${res.receipt}." else ""
              DpcController.triggerImmediateCheckIn(getApplication())
              _uiFeedback.update {
                it.copy(
                  isBusy = false,
                  statusBanner = "Payment confirmed (${res.state})$amountPart.$receiptPart Syncing unlock...",
                  errorBanner = null,
                )
              }
            }
            else -> {
              // 200 OK with paid: false (e.g., state = NOT_FOUND / PENDING) is an informational status, not an error.
              _uiFeedback.update {
                it.copy(
                  isBusy = false,
                  statusBanner = "${res.state}: ${res.message}",
                  errorBanner = null,
                )
              }
            }
          }
        }
        .onFailure { err ->
          val deviceId = snap.enrollment?.deviceId.orEmpty()
          val firestoreSummary =
            if (deviceId.isNotBlank()) {
              try {
                val dbId = getApplication<Application>().getString(R.string.portal_firestore_database_id)
                val doc =
                  FirebaseFirestore.getInstance(dbId)
                    .collection("devices")
                    .document(deviceId)
                    .get()
                    .await()
                if (doc.exists()) {
                  val remoteLock = doc.getString("lockState") ?: "UNKNOWN"
                  val remotePaid = doc.getLong("paidCents") ?: 0L
                  " Firestore device status: $remoteLock (paidCents=$remotePaid)."
                } else {
                  ""
                }
              } catch (ce: CancellationException) {
                throw ce
              } catch (_: Exception) {
                ""
              }
            } else {
              ""
            }
          _uiFeedback.update {
            it.copy(
              isBusy = false,
              errorBanner = "${err.message ?: "Verification failed"}$firestoreSummary",
            )
          }
        }
    }
  }

  fun attemptStaffRelease(code: String): Boolean {
    val result = DpcController.verifyAndReleaseWithStaffCode(getApplication(), code)
    return result.fold(
      onSuccess = {
        _uiFeedback.update {
          it.copy(statusBanner = "Device financing restrictions released.", errorBanner = null)
        }
        true
      },
      onFailure = { err ->
        _uiFeedback.update {
          it.copy(errorBanner = err.message ?: "Invalid staff release code.")
        }
        false
      },
    )
  }

  fun dialNumber(phone: String) {
    if (phone.isBlank()) return
    val intent =
      Intent(Intent.ACTION_DIAL, Uri.parse("tel:${phone.trim()}")).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK
      }
    runCatching { getApplication<Application>().startActivity(intent) }
      .onFailure {
        _uiFeedback.update { it.copy(errorBanner = "No dialer app available on this device.") }
      }
  }

  fun clearBanners() {
    _uiFeedback.update { it.copy(statusBanner = null, errorBanner = null) }
  }
}
