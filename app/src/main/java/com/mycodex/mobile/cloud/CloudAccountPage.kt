package com.mycodex.mobile.cloud

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import android.os.SystemClock
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.mycodex.mobile.AppCard
import com.mycodex.mobile.AppSettingsGroup
import com.mycodex.mobile.AppSettingsGroupDivider
import com.mycodex.mobile.DestructiveOutlinedButton
import com.mycodex.mobile.TitledAlertDialog
import com.mycodex.mobile.WorkRow
import com.mycodex.mobile.destructiveTextButtonColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun accountFormTitle(purpose: String, signedIn: Boolean): String = when (purpose) {
    "login" -> if (signedIn) "账号与安全" else "登录 MyCodex 账号"
    // Phone registration is off: accounts are created on the computer. It returns by restoring every
    // "Phone registration" comment in this file and CloudDirectory.kt.
    // "register" -> "注册账号"
    "reset" -> if (signedIn) "修改登录密码" else "找回密码"
    "contacts" -> "管理邮箱和手机号"
    "bindEmail" -> "绑定邮箱"
    "bindPhone" -> "绑定手机号"
    "unbindEmail" -> "解绑邮箱"
    "unbindPhone" -> "解绑手机号"
    "membership" -> "云端会员"
    else -> "MyCodex 账号"
}

@Composable
internal fun CloudAccountPage(directory: CloudDirectory, signedIn: Boolean, padding: PaddingValues,
                             purpose: String, onPurposeChange: (String) -> Unit,
                             onContinue: () -> Unit, onLogout: () -> Unit, onBack: () -> Unit,
                             onAccountDeleted: (String) -> Unit = {}) {
    val accountId by directory.sessions.accountId.collectAsState()
    var email by rememberSaveable(accountId) { mutableStateOf("") }
    var password by remember(accountId) { mutableStateOf("") }
    var code by remember(accountId) { mutableStateOf("") }
    val sent = directory.sentCode(email, purpose, accountId)
    var remaining by remember(sent) { mutableIntStateOf(sent?.resendSeconds(SystemClock.elapsedRealtime()) ?: 0) }
    LaunchedEffect(sent) {
        while (sent != null && remaining > 0) {
            kotlinx.coroutines.delay(1000)
            remaining = sent.resendSeconds(SystemClock.elapsedRealtime())
        }
    }
    var sendResult by rememberSaveable(accountId) { mutableStateOf<String?>(null) }
    var status by remember(accountId) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val changingPassword = signedIn && purpose == "reset"
    val binding = purpose in listOf("bindEmail","bindPhone")
    val unbinding = purpose in listOf("unbindEmail","unbindPhone")
    val contactEdit = binding || unbinding
    var contacts by remember(accountId) { mutableStateOf<Pair<String, String>?>(null) }
    val membership by directory.sessions.membership.collectAsState()
    suspend fun loadContacts() {
        val account = directory.accountInfo()
        contacts = account.getString("email") to account.optString("phone")
    }
    var confirmDelete by remember(accountId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun changePage(next: String) {
        onPurposeChange(next)
        password = ""
        code = ""
        status = ""
    }
    androidx.activity.compose.BackHandler {
        if (!busy) { if (purpose == "login") onBack() else changePage(if (contactEdit) "contacts" else "login") }
    }
    val actionLabel = if (purpose == "login") "登录" else accountFormTitle(purpose, signedIn)
    fun submit(sendingCode: Boolean = false, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { status = ""; action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) {
                val message = (e as? CloudError)?.userMessage() ?: "无法访问账号服务，请检查网络后重试。"
                if (sendingCode) sendResult = "验证码发送失败。$message" else status = message
            }
            finally { busy = false }
        }
    }
    LaunchedEffect(accountId, purpose) {
        if (signedIn && purpose == "contacts" && contacts == null) submit { loadContacts() }
        if (signedIn && purpose == "login") runCatching { directory.accountInfo() }
    }
    val endedReason by directory.sessions.endedReason.collectAsState()
    LaunchedEffect(endedReason, signedIn, purpose) {
        val reason = endedReason
        if (!signedIn && purpose == "login" && reason != null) {
            status = reason
            directory.sessions.consumeEndedReason(reason)
        }
    }
    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (signedIn && purpose == "membership") {
            CloudMembershipSection(directory)
        } else if (signedIn && purpose == "contacts") {
            Text("至少保留一种已验证的联系方式。")
            contacts?.let { (boundEmail, boundPhone) ->
                if (boundEmail.isBlank() != boundPhone.isBlank()) Text("当前仅有一种登录方式，先绑定另一种即可解绑。")
                for ((type, label, address) in listOf(Triple("Email","邮箱",boundEmail),Triple("Phone","手机号",boundPhone))) {
                    AppCard {
                        Text("$label：" + address.ifBlank { "未绑定" })
                        val linked = address.isNotEmpty()
                        val enabled = !busy && (!linked || boundPhone.isNotEmpty() && boundEmail.isNotEmpty())
                        val open = {
                            email = address
                            changePage((if (linked) "unbind" else "bind") + type)
                        }
                        if (linked) DestructiveOutlinedButton(onClick = open, enabled = enabled) { Text("解绑$label") }
                        else Button(onClick = open, enabled = enabled) { Text("绑定$label") }
                    }
                }
            } ?: if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                TextButton(onClick = { submit { loadContacts() } }) { Text("重新加载绑定信息") }
            }
        } else if (signedIn && purpose == "login") {
            val login = remember(accountId) { directory.lastLoginIdentifier() }?.takeIf { it.isNotBlank() }
            AppCard {
                login?.let { Text("登录账号：$it") }
                membership?.let { Text(it.summaryText()) }
                Button(onClick = { changePage("membership") }, enabled = !busy) { Text("开通 / 续费云端会员") }
            }
            AppSettingsGroup {
                WorkRow("管理邮箱和手机号", enabled = !busy) { contacts = null; changePage("contacts") }
                AppSettingsGroupDivider()
                remember(accountId) { directory.deviceLabel() }?.let {
                    Text("本机设备标识：$it", Modifier.padding(16.dp))
                    AppSettingsGroupDivider()
                }
                WorkRow("修改登录密码", enabled = !busy) { submit {
                    val account=directory.accountInfo()
                    email=account.getString("email").ifBlank { account.getString("phone") }
                    changePage("reset")
                } }
            }
            AppSettingsGroup {
                WorkRow("退出账号", enabled = !busy) { submit { directory.logout(); onLogout() } }
                AppSettingsGroupDivider()
                WorkRow("注销 MyCodex 全局账号", enabled = !busy, destructive = true) { confirmDelete = true }
            }
            if (confirmDelete) TitledAlertDialog(onDismissRequest={confirmDelete=false},title = "永久注销账号？",
                text={Text("设备授权、任务提醒和云保险库将被删除。")},
                confirmButton={TextButton(onClick={confirmDelete=false; submit {
                    val deleted = accountId
                    directory.deleteAccount()
                    if (deleted != null) onAccountDeleted(deleted)
                    onLogout()
                }}, colors = destructiveTextButtonColors()) { Text("永久注销") }},
                dismissButton={TextButton(onClick={confirmDelete=false}) {Text("保留账号")}})
        } else AppCard {
            OutlinedTextField(email,{email=it;code=""},label={Text(if (!contactEdit) "邮箱或手机号" else if (purpose.endsWith("Email")) "邮箱" else "中国大陆手机号")},singleLine=true,enabled=!busy && !changingPassword && !unbinding,
                modifier=Modifier.fillMaxWidth(),keyboardOptions=KeyboardOptions(keyboardType=if (contactEdit && purpose.endsWith("Phone")) KeyboardType.Phone else KeyboardType.Email))
            OutlinedTextField(password,{password=it},label={Text(if(purpose=="login" || contactEdit) "密码" else "设置新密码（至少八个字符）")},singleLine=true,
                enabled=!busy,modifier=Modifier.fillMaxWidth(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),visualTransformation=PasswordVisualTransformation())
            if(purpose!="login" && !unbinding) {
                Button(onClick = { submit(sendingCode = true) {
                    directory.requestCode(email, purpose)
                    code = ""
                    sendResult = "验证码已发送，请查收。"
                } }, enabled = !busy && email.isNotBlank() && remaining == 0 && (!binding || email.contains("@") == purpose.endsWith("Email"))) {
                    Text(when {
                        remaining > 0 -> "重新获取（${remaining} 秒）"
                        sent != null -> "重新获取验证码"
                        else -> "获取验证码"
                    })
                }
                OutlinedTextField(code,{code=it.filter { c -> c in '0'..'9' }.take(6)},singleLine=true,enabled=!busy,label={Text("六位验证码")},
                    modifier=Modifier.fillMaxWidth(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.NumberPassword))
            }
            Button(onClick={submit {
                if (email.isBlank() || password.isEmpty()) {
                    status = "请输入邮箱或手机号和密码。"
                    return@submit
                }
                if (contactEdit) {
                    val challenge = if (binding) sent?.challenge ?: return@submit else null
                    directory.changeContact(email,password,challenge,code)
                    contacts = null
                    changePage("contacts")
                    return@submit
                }
                val id=if(purpose=="login") directory.requestCode(email,purpose) else sent?.challenge ?: return@submit
                directory.login(id,code,password,email.trim())
                changePage("login")
                if (changingPassword) status = PASSWORD_UPDATED else onContinue()
            }},enabled=!busy && (purpose=="login" || unbinding && password.isNotEmpty() || (email.isNotBlank() && password.isNotEmpty() && sent != null && code.length==6)),
                modifier=Modifier.fillMaxWidth(),
                colors=if (unbinding) ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError) else ButtonDefaults.buttonColors()) {Text(actionLabel)}
            if (purpose == "login") {
                // Phone registration:
                // TextButton(onClick={changePage("register")},enabled=!busy) { Text("注册") }
                TextButton(onClick={changePage("reset")},enabled=!busy) { Text("找回密码") }
                Text("还没有账号？请先在电脑上的 MyCodex 注册。")
            }
        }
        sendResult?.let { message ->
            val confirm = remember { FocusRequester() }
            TitledAlertDialog(onDismissRequest = { sendResult = null }, title = "验证码",
                text = { Text(message) }, confirmButton = {
                    TextButton(onClick = { sendResult = null }, modifier = Modifier.focusRequester(confirm)) { Text("确定") }
                    LaunchedEffect(Unit) { confirm.requestFocus() }
                })
        }
        if(status.isNotEmpty()) Text(status,Modifier.semantics { liveRegion=LiveRegionMode.Polite })
    }
    // Success is announced once and then removed, so no persistent receipt row remains on the account page.
    LaunchedEffect(status) {
        if (status == PASSWORD_UPDATED) {
            kotlinx.coroutines.delay(SUCCESS_NOTICE_MILLIS)
            status = ""
        }
    }
}

private const val PASSWORD_UPDATED = "密码已更新。"
private const val SUCCESS_NOTICE_MILLIS = 4000L
