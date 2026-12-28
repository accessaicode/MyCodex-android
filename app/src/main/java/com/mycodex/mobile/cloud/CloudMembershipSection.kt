package com.mycodex.mobile.cloud

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mycodex.mobile.AppCard
import com.mycodex.mobile.AppSettingsGroup
import com.mycodex.mobile.AppSettingsGroupDivider
import com.mycodex.mobile.checkboxRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Paying happens in Alipay; what was paid shows up here by itself. */
@Composable
internal fun CloudMembershipSection(directory: CloudDirectory) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var snapshot by remember { mutableStateOf<BillingPlansSnapshot?>(null) }
    var selectedPlanCode by remember { mutableStateOf("") }
    var termsAccepted by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    // The order whose payment is awaited. It outlives the activity, which can be recreated while Alipay is open.
    var awaitedOrder by rememberSaveable { mutableStateOf("") }
    var awaitedUntil by rememberSaveable { mutableLongStateOf(0L) }

    suspend fun readPlans() {
        val data = directory.billingPlans()
        snapshot = data
        if (data.available.none { it.code == selectedPlanCode }) selectedPlanCode = data.available.firstOrNull()?.code.orEmpty()
    }

    /** What is on offer has changed, for example after a payment. The message on the page stays. */
    suspend fun updatePlans() {
        try { readPlans() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {}
    }

    fun loadPlans() {
        if (busy) return
        busy = true
        status = "正在加载会员套餐…"
        scope.launch {
            try {
                readPlans()
                status = when {
                    snapshot?.paymentEnabled != true -> "在线支付通道暂未就绪，请稍后再试。"
                    snapshot?.available.isNullOrEmpty() -> "暂时没有可以购买的套餐。"
                    awaitedOrder.isNotEmpty() -> "正在确认付款结果…"
                    else -> ""
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                status = (e as? CloudError)?.userMessage() ?: "无法加载会员套餐，请检查网络后重试。"
            } finally {
                busy = false
            }
        }
    }

    suspend fun orderStatus(order: String) = directory.pollBillingOrder(order).order.status

    /** Reports how the awaited order ended. */
    suspend fun finish(result: String?) {
        val order = awaitedOrder
        status = when (result) {
            "paid" -> "支付成功！云端会员已立即生效。"
            // Cloud lets an order expire without asking Alipay once more, so a late payment may still come through.
            null, "expired" -> "没有查到付款结果。如果已经付款，稍后重新打开本页即可看到会员状态。"
            else -> "订单已关闭，请重新发起支付。"
        }
        updatePlans()
        if (awaitedOrder == order) awaitedOrder = ""
    }

    fun pay(plan: BillingPlan, termsVersion: String) {
        if (busy) return
        if (!termsAccepted) {
            status = "请先勾选“我已了解并同意”，再点支付。"
            return
        }
        busy = true
        status = "正在创建支付订单…"
        scope.launch {
            try {
                // The order before this one may just have been paid; nobody should pay twice by accident.
                val paid = awaitedOrder.isNotEmpty() && try { orderStatus(awaitedOrder) == "paid" }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { false }
                if (paid) {
                    finish("paid")
                    return@launch
                }
                val order = directory.createBillingOrder(plan.code, ALIPAY, termsVersion)
                if (order.payMethod != ALIPAY) {
                    status = "订单的支付方式与选择不一致，请重新下单。"
                    return@launch
                }
                val url = alipayPaymentUrl(order.payInfo)
                if (url.isNullOrBlank()) {
                    status = "未获取到支付跳转链接，请稍后重试。"
                    return@launch
                }
                val opened = runCatching {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try {
                        context.startActivity(intent.setPackage("com.eg.android.AlipayGphone"))
                    } catch (_: ActivityNotFoundException) {
                        context.startActivity(intent.setPackage(null))
                    }
                }.isSuccess
                status = if (opened) "已打开支付宝（¥${order.amountYuan}）。付款后回到这里，会自动确认结果。"
                    else "未能打开支付宝，请确认已安装后重试。"
                awaitedUntil = order.expiresAtElapsedMs
                awaitedOrder = order.outTradeNo
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                status = (e as? CloudError)?.userMessage() ?: "下单失败，请检查网络后重试。"
                if ((e as? CloudError)?.code == "trial_already_used") updatePlans()
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) { loadPlans() }
    // The membership can also be bought on the computer in the meantime.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (snapshot?.paymentEnabled != true) loadPlans() else if (!busy) scope.launch { updatePlans() }
    }
    LaunchedEffect(awaitedOrder) {
        val order = awaitedOrder.ifEmpty { return@LaunchedEffect }
        val result = awaitPayment(awaitedUntil, SystemClock::elapsedRealtime) { orderStatus(order) }
        // A new order may be on its way; if it is placed, it is the one to report on.
        snapshotFlow { busy }.first { !it }
        if (awaitedOrder == order) finish(result)
    }

    val membership by directory.sessions.membership.collectAsState()
    AppCard {
        membership?.let { Text(it.summaryText()) }
        Text("云端会员专享手机远程连接与凭据云同步，桌面端本地功能永久免费。")
    }

    val offer = snapshot
    val plans = offer?.available.orEmpty()
    if (offer != null && plans.isNotEmpty()) {
        AppSettingsGroup {
            Column(Modifier.selectableGroup()) {
                plans.forEachIndexed { index, plan ->
                    if (index > 0) AppSettingsGroupDivider()
                    val selected = plan.code == selectedPlanCode
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected, enabled = !busy, role = Role.RadioButton) { selectedPlanCode = plan.code }
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected, onClick = null, enabled = !busy)
                        Spacer(Modifier.width(16.dp))
                        Text("${plan.name} — ¥${plan.priceYuan}（${plan.durationDays}天）")
                    }
                }
            }
        }

        AppSettingsGroup {
            Row(
                Modifier
                    .fillMaxWidth()
                    .checkboxRow(termsAccepted, enabled = !busy) { termsAccepted = it }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(termsAccepted, onCheckedChange = null, enabled = !busy, modifier = Modifier.clearAndSetSemantics {})
                Spacer(Modifier.width(16.dp))
                Text("我已了解并同意：" + offer.termsText.ifBlank { "云端会员属于虚拟数字服务，开通后立即生效，一经购买不支持无理由退款。" })
            }
        }

        plans.find { it.code == selectedPlanCode }?.let { plan ->
            Button(
                onClick = { pay(plan, offer.termsVersion) },
                enabled = !busy && offer.paymentEnabled,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("支付宝支付 ¥${plan.priceYuan}")
            }
        }
    }

    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (status.isNotEmpty()) Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    if (!busy && status.isNotEmpty() && offer?.paymentEnabled != true) TextButton(onClick = { loadPlans() }) { Text("重新加载") }
}

private const val ALIPAY = "alipay_native"
private const val ORDER_LIFETIME_MS = 15 * 60_000L

/**
 * Asks for the order's status until it is settled: from 5 seconds after ordering, every 3 seconds for the first
 * 2 minutes, then every 5 seconds, and a last time when the order expires, also if the app was asleep until later.
 * Returns the settled status, or null if there is none.
 */
internal suspend fun awaitPayment(expiresAt: Long, now: () -> Long, readStatus: suspend () -> String): String? {
    val end = expiresAt.coerceAtMost(now() + ORDER_LIFETIME_MS)
    val createdAt = end - ORDER_LIFETIME_MS
    delay((createdAt + 5_000L - now()).coerceAtLeast(0))
    while (true) {
        try {
            val status = readStatus()
            if (status in setOf("paid", "expired", "closed", "refund_pending", "refunded")) return status
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A network error says nothing about the payment.
        }
        val time = now()
        if (time >= end) return null
        delay((if (time - createdAt < 120_000L) 3_000L else 5_000L).coerceAtMost(end - time))
    }
}
