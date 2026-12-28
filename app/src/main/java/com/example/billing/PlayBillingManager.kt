package com.example.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class BillingState(
    val isConnected: Boolean = false,
    val isProActive: Boolean = false,
    val isPendingPurchase: Boolean = false,
    val isLoading: Boolean = false,
    val formattedPrice: String? = null,
    val billingMessage: String? = null
)

/**
 * Manages real Google Play Billing Library 9.x subscription state for
 * LockGuard Pro (required for Google Drive cloud backup).
 *
 * Configure subscription product ID [SUBSCRIPTION_ID_PRO] in Google Play Console
 * under Monetize -> Products -> Subscriptions.
 */
class PlayBillingManager(private val context: Context) : PurchasesUpdatedListener {

    private val _billingState = MutableStateFlow(BillingState())
    val billingState: StateFlow<BillingState> = _billingState.asStateFlow()

    @Volatile
    private var proProductDetails: ProductDetails? = null

    private val isConnecting = AtomicBoolean(false)

    private val billingClient: BillingClient? = runCatching {
        BillingClient.newBuilder(context.applicationContext)
            .setListener(this)
            .enablePendingPurchases(
                PendingPurchasesParams.newBuilder()
                    .enableOneTimeProducts()
                    .enablePrepaidPlans()
                    .build()
            )
            .enableAutoServiceReconnection()
            .build()
    }.getOrNull()

    fun connectAndRefresh() {
        val client = billingClient ?: run {
            _billingState.update {
                it.copy(
                    isConnected = false,
                    isLoading = false,
                    billingMessage = "Google Play Billing unavailable on this device."
                )
            }
            return
        }
        if (runCatching { client.isReady }.getOrDefault(false)) {
            queryProductDetails()
            queryExistingSubscriptions()
            return
        }
        if (!isConnecting.compareAndSet(false, true)) return
        _billingState.update { it.copy(isLoading = true) }
        val started = runCatching {
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(billingResult: BillingResult) {
                    isConnecting.set(false)
                    if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                        _billingState.update { it.copy(isConnected = true, isLoading = false, billingMessage = null) }
                        queryProductDetails()
                        queryExistingSubscriptions()
                    } else {
                        _billingState.update {
                            it.copy(
                                isConnected = false,
                                isLoading = false,
                                billingMessage = formatBillingError(billingResult)
                            )
                        }
                    }
                }

                override fun onBillingServiceDisconnected() {
                    isConnecting.set(false)
                    _billingState.update { it.copy(isConnected = false, isLoading = false) }
                }
            })
        }
        if (started.isFailure) {
            isConnecting.set(false)
            _billingState.update {
                it.copy(
                    isConnected = false,
                    isLoading = false,
                    billingMessage = started.exceptionOrNull()?.localizedMessage
                        ?: "Could not start Google Play Billing."
                )
            }
        }
    }

    /**
     * Refreshes the user's real Play Store subscription entitlement synchronously
     * (used by background IntruderCaptureService before uploading to Google Drive).
     */
    suspend fun refreshEntitlementSuspend(): Boolean {
        val client = billingClient ?: return false
        if (!runCatching { client.isReady }.getOrDefault(false)) {
            val connected = suspendCancellableCoroutine<Boolean> { cont ->
                val started = runCatching {
                    client.startConnection(object : BillingClientStateListener {
                        override fun onBillingSetupFinished(result: BillingResult) {
                            isConnecting.set(false)
                            val ok = result.responseCode == BillingClient.BillingResponseCode.OK
                            _billingState.update { it.copy(isConnected = ok) }
                            if (cont.isActive) cont.resume(ok)
                        }

                        override fun onBillingServiceDisconnected() {
                            isConnecting.set(false)
                            _billingState.update { it.copy(isConnected = false) }
                            if (cont.isActive) cont.resume(false)
                        }
                    })
                }
                if (started.isFailure && cont.isActive) cont.resume(false)
            }
            if (!connected) return _billingState.value.isProActive
        }

        return suspendCancellableCoroutine { cont ->
            val params = QueryPurchasesParams.newBuilder()
                .setProductType(BillingClient.ProductType.SUBS)
                .build()
            val queried = runCatching {
                client.queryPurchasesAsync(params) { result, purchases ->
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                        processPurchases(purchases)
                    }
                    if (cont.isActive) cont.resume(_billingState.value.isProActive)
                }
            }
            if (queried.isFailure && cont.isActive) cont.resume(_billingState.value.isProActive)
        }
    }

    fun launchSubscriptionFlow(activity: Activity): String? {
        val client = billingClient ?: return "Google Play Billing unavailable on this device."
        if (!runCatching { client.isReady }.getOrDefault(false)) {
            connectAndRefresh()
            return "Connecting to Google Play Billing. Please try again in a moment."
        }
        val details = proProductDetails
        if (details == null) {
            queryProductDetails()
            return "Subscription '$SUBSCRIPTION_ID_PRO' not found on Google Play yet. Upload to Play Console Internal Testing and create this subscription ID."
        }
        val offerToken = details.subscriptionOfferDetails?.firstOrNull()?.offerToken
        if (offerToken.isNullOrBlank()) {
            return "No active base plan or offer configured for '$SUBSCRIPTION_ID_PRO' in Play Console."
        }

        val productParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
            .setOfferToken(offerToken)
            .build()

        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productParams))
            .build()

        val result = runCatching { client.launchBillingFlow(activity, flowParams) }.getOrNull()
            ?: return "Could not open Google Play purchase sheet."
        return if (result.responseCode == BillingClient.BillingResponseCode.OK) {
            null
        } else {
            formatBillingError(result)
        }
    }

    fun restorePurchases() {
        val client = billingClient ?: return
        if (!runCatching { client.isReady }.getOrDefault(false)) {
            connectAndRefresh()
            return
        }
        _billingState.update { it.copy(isLoading = true) }
        queryProductDetails()
        queryExistingSubscriptions()
    }

    override fun onPurchasesUpdated(billingResult: BillingResult, purchases: MutableList<Purchase>?) {
        when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                processPurchases(purchases.orEmpty())
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                _billingState.update { it.copy(billingMessage = "Subscription purchase cancelled.") }
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                queryExistingSubscriptions()
            }
            else -> {
                _billingState.update { it.copy(billingMessage = formatBillingError(billingResult)) }
            }
        }
    }

    private fun queryProductDetails() {
        val client = billingClient ?: return
        val product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(SUBSCRIPTION_ID_PRO)
            .setProductType(BillingClient.ProductType.SUBS)
            .build()
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(listOf(product))
            .build()

        runCatching {
            client.queryProductDetailsAsync(params) { billingResult, queryResult ->
                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    val details = queryResult.productDetailsList.firstOrNull {
                        it.productId == SUBSCRIPTION_ID_PRO
                    }
                    proProductDetails = details
                    val priceText = details?.subscriptionOfferDetails
                        ?.firstOrNull()
                        ?.pricingPhases
                        ?.pricingPhaseList
                        ?.lastOrNull()
                        ?.formattedPrice

                    _billingState.update {
                        it.copy(
                            formattedPrice = priceText,
                            isLoading = false,
                            billingMessage = if (details == null) {
                                "Publish to Play Console and create subscription '$SUBSCRIPTION_ID_PRO' to enable purchases."
                            } else {
                                null
                            }
                        )
                    }
                } else {
                    _billingState.update {
                        it.copy(
                            isLoading = false,
                            billingMessage = formatBillingError(billingResult)
                        )
                    }
                }
            }
        }
    }

    private fun queryExistingSubscriptions() {
        val client = billingClient ?: return
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .build()
        runCatching {
            client.queryPurchasesAsync(params) { billingResult, purchases ->
                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    processPurchases(purchases)
                } else {
                    _billingState.update {
                        it.copy(
                            isLoading = false,
                            billingMessage = formatBillingError(billingResult)
                        )
                    }
                }
            }
        }
    }

    private fun processPurchases(purchases: List<Purchase>) {
        var hasActivePro = false
        var hasPendingPro = false

        for (purchase in purchases) {
            if (!purchase.products.contains(SUBSCRIPTION_ID_PRO)) continue
            when (purchase.purchaseState) {
                Purchase.PurchaseState.PURCHASED -> {
                    hasActivePro = true
                    if (!purchase.isAcknowledged) {
                        acknowledgePurchase(purchase)
                    }
                }
                Purchase.PurchaseState.PENDING -> {
                    hasPendingPro = true
                }
                else -> Unit
            }
        }

        _billingState.update {
            it.copy(
                isProActive = hasActivePro,
                isPendingPurchase = hasPendingPro && !hasActivePro,
                isLoading = false,
                billingMessage = when {
                    hasActivePro -> null
                    hasPendingPro -> "Payment pending confirmation from Google Play."
                    else -> it.billingMessage
                }
            )
        }
    }

    private fun acknowledgePurchase(purchase: Purchase) {
        val client = billingClient ?: return
        val params = AcknowledgePurchaseParams.newBuilder()
            .setPurchaseToken(purchase.purchaseToken)
            .build()
        runCatching {
            client.acknowledgePurchase(params) { /* Handled via next query if transient error */ }
        }
    }

    private fun formatBillingError(result: BillingResult): String {
        return when (result.responseCode) {
            BillingClient.BillingResponseCode.BILLING_UNAVAILABLE ->
                "Google Play Billing unavailable on this device or store account."
            BillingClient.BillingResponseCode.ITEM_UNAVAILABLE ->
                "Subscription '$SUBSCRIPTION_ID_PRO' is unavailable. Configure it in Play Console."
            BillingClient.BillingResponseCode.NETWORK_ERROR,
            BillingClient.BillingResponseCode.SERVICE_DISCONNECTED,
            BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE ->
                "Could not reach Google Play Store. Check your connection."
            BillingClient.BillingResponseCode.DEVELOPER_ERROR ->
                "Play Billing setup error. Ensure app is signed and listed on Play Console."
            else -> result.debugMessage.ifBlank { "Billing error (${result.responseCode})." }
        }
    }

    fun release() {
        runCatching { billingClient?.endConnection() }
    }

    companion object {
        const val SUBSCRIPTION_ID_PRO = "lockguard_pro_drive"
    }
}
