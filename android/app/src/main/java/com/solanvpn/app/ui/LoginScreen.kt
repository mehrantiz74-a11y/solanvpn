package com.solanvpn.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CardGiftcard
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.solanvpn.app.R

@Composable
fun LoginScreen(
    state: UiState,
    onChange: ((UiState) -> UiState) -> Unit,
    onLogin: () -> Unit,
    onSaveApi: (String) -> Unit,
    onOffline: () -> Unit,
    onPurchase: () -> Unit,
) {
    CosmicBackground {
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(18.dp))
            Box(Modifier.size(108.dp).glass(28.dp), contentAlignment = Alignment.Center) {
                Image(
                    painter = painterResource(BrandIcons.colorRes(state.brandIcon)),
                    contentDescription = stringResource(R.string.app_name),
                    modifier = Modifier.size(78.dp).clip(RoundedCornerShape(20.dp)),
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(stringResource(R.string.app_name), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 28.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                L10n.tr(stringResource(R.string.tagline)),
                color = Solan.muted,
                fontFamily = Vazir,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            SegmentBar(state.loginTab) { tab -> onChange { it.copy(loginTab = tab, error = null) } }
            Spacer(Modifier.height(14.dp))
            Column(Modifier.fillMaxWidth().glass(24.dp).padding(16.dp)) {
                when (state.loginTab) {
                    0 -> {
                        Hint(L10n.tr("نام کاربری و رمز عبور اشتراک را وارد کنید."))
                        Field(state.username, L10n.tr("نام کاربری")) { value -> onChange { it.copy(username = value) } }
                        Spacer(Modifier.height(10.dp))
                        PasswordField(state.password, state.showPassword, { onChange { it.copy(showPassword = !it.showPassword) } }) { value ->
                            onChange { it.copy(password = value) }
                        }
                        Spacer(Modifier.height(14.dp))
                        GradientButton(if (state.busy) L10n.tr("در حال ورود…") else L10n.tr("ورود  >"), enabled = !state.busy, onClick = onLogin)
                    }
                    1 -> {
                        Hint(L10n.tr("کلید اشتراکی که بعد از خرید گرفتی را وارد کن؛ همان کلید ویندوز و مک هم اینجا کار می‌کند."))
                        Field(state.key, L10n.tr("کلید اشتراک"), Icons.Outlined.Key) { value -> onChange { it.copy(key = value) } }
                        Spacer(Modifier.height(14.dp))
                        GradientButton(if (state.busy) L10n.tr("در حال ورود…") else L10n.tr("ورود  >"), enabled = !state.busy, onClick = onLogin)
                    }
                    2 -> {
                        Hint(L10n.tr("اشتراک روی ویندوز، مک یا گوشی دیگری است؟ آنجا در «اشتراک» ← «دستگاه‌ها» دکمه «افزودن دستگاه» را بزن و کد ۸ رقمی را اینجا وارد کن. اگر پلنت چنددستگاهی باشد، هر دو هم‌زمان کار می‌کنند."))
                        Field(state.linkCodeInput, L10n.tr("کد ۸ رقمی"), Icons.Outlined.Fingerprint, KeyboardType.Number) { value ->
                            onChange { it.copy(linkCodeInput = value.filter { ch -> ch.isDigit() }.take(8)) }
                        }
                        Spacer(Modifier.height(14.dp))
                        GradientButton(if (state.busy) L10n.tr("در حال اتصال…") else L10n.tr("اتصال به اشتراک  >"), enabled = !state.busy, onClick = onLogin)
                    }
                    else -> {
                        Hint(
                            if (state.guestEnabled) L10n.tr("ورود رایگان آزمایشی فعال است. برای ادامه وارد شوید.")
                            else L10n.tr("ورود رایگان فعلاً در پنل مدیریت خاموش است."),
                        )
                        GradientButton(
                            if (state.busy) L10n.tr("در حال ورود…") else L10n.tr("ورود رایگان  >"),
                            enabled = !state.busy && state.guestEnabled,
                            onClick = onLogin,
                        )
                    }
                }
                if (state.apiOpen || state.apiBase.isBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Field(state.apiBase, L10n.tr("آدرس سرور، مثلاً https://panel.example.com")) { value -> onChange { it.copy(apiBase = value) } }
                    Spacer(Modifier.height(8.dp))
                    Text(L10n.tr("ذخیره آدرس سرور"), color = Solan.accent, fontFamily = Vazir, modifier = Modifier.clickable { onSaveApi(state.apiBase) })
                } else {
                    Spacer(Modifier.height(8.dp))
                    Text(L10n.tr("آدرس سرور"), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp, modifier = Modifier.clickable { onChange { it.copy(apiOpen = true) } })
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth().glass(18.dp).clickable { onChange { it.copy(referralOpen = !it.referralOpen) } }.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.CardGiftcard, contentDescription = null, tint = Solan.accent)
                Spacer(Modifier.width(10.dp))
                Text(L10n.tr("کد معرف داری؟"), color = Solan.text, fontFamily = Vazir, modifier = Modifier.weight(1f))
            }
            if (state.referralOpen) {
                Spacer(Modifier.height(8.dp))
                Field(state.referral, L10n.tr("کد معرف (اختیاری)")) { value -> onChange { it.copy(referral = value) } }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().glass(18.dp).clickable(onClick = onPurchase).padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Outlined.AccountBalanceWallet, contentDescription = null, tint = Solan.muted)
                Spacer(Modifier.width(8.dp))
                Text(L10n.tr("خرید اشتراک"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Medium)
            }
            if (state.offlineAvailable) {
                Spacer(Modifier.height(12.dp))
                Text(L10n.tr("ورود آفلاین"), color = Solan.accent, fontFamily = Vazir, modifier = Modifier.clickable(onClick = onOffline))
            }
            state.error?.let {
                Spacer(Modifier.height(10.dp))
                Text(L10n.tr(it), color = Solan.danger, fontFamily = Vazir, textAlign = TextAlign.Center)
            }
            state.info?.let {
                Spacer(Modifier.height(8.dp))
                Text(L10n.tr(it), color = Solan.green, fontFamily = Vazir, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SegmentBar(selected: Int, onSelect: (Int) -> Unit) {
    val labels = listOf(L10n.tr("حساب کاربری"), L10n.tr("کلید"), L10n.tr("کد اتصال"), L10n.tr("رایگان"))
    Row(Modifier.fillMaxWidth().glass(28.dp).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEachIndexed { index, label ->
            val on = index == selected
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).background(if (on) Color(0xFF2A3358) else Color.Transparent)
                    .clickable { onSelect(index) }.padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(L10n.tr(label), color = if (on) Solan.text else Solan.muted, fontFamily = Vazir, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(L10n.tr(text), color = Solan.muted, fontFamily = Vazir, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp))
}

@Composable
private fun Field(
    value: String,
    placeholder: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    keyboard: KeyboardType = KeyboardType.Text,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        placeholder = { Text(L10n.tr(placeholder), fontFamily = Vazir, color = Solan.muted) },
        trailingIcon = if (icon == null) null else ({ Icon(icon, contentDescription = null, tint = Solan.muted) }),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        shape = RoundedCornerShape(16.dp),
        colors = fieldColors(),
    )
}

@Composable
private fun PasswordField(value: String, visible: Boolean, onToggle: () -> Unit, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        placeholder = { Text(L10n.tr("رمز عبور"), fontFamily = Vazir, color = Solan.muted) },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = onToggle) {
                Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, contentDescription = L10n.tr("نمایش رمز"), tint = Solan.muted)
            }
        },
        shape = RoundedCornerShape(16.dp),
        colors = fieldColors(),
    )
}

@Composable
fun GradientButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(16.dp))
            .background(if (enabled) Solan.button else androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFF3A4060), Color(0xFF3A4060))))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(L10n.tr(label), color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Solan.accent,
    unfocusedBorderColor = Solan.stroke,
    focusedTextColor = Solan.text,
    unfocusedTextColor = Solan.text,
    cursorColor = Solan.accent,
    focusedContainerColor = Color(0xFF101526),
    unfocusedContainerColor = Color(0xFF101526),
)
