package com.garminanalysis.app.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.garminanalysis.app.AppViewModel
import com.garminanalysis.app.ui.theme.Alert

@Composable
fun SettingsScreen(vm: AppViewModel, modifier: Modifier = Modifier) {
    val user = vm.activeUser
    val context = LocalContext.current
    var displayName by remember(user) { mutableStateOf(user?.optString("display_name").orEmpty().ifBlank { "我的配置" }) }
    var apiKey by remember { mutableStateOf("") }
    var region by remember(user) { mutableStateOf(user?.optString("region", "global") ?: "global") }
    var sex by remember(user) { mutableStateOf(user?.optString("sex", "unknown") ?: "unknown") }
    var age by remember(user) {
        mutableStateOf(if (user == null || user.isNull("age")) "" else user.opt("age").toString())
    }
    var hrMax by remember(user) {
        mutableStateOf(if (user == null || user.isNull("hr_max")) "" else user.opt("hr_max").toString())
    }
    var deepseek by remember { mutableStateOf("") }
    var interval by remember(vm.syncPolicy) {
        mutableStateOf(vm.syncPolicy.optInt("min_interval_minutes", 15).toString())
    }
    var dailyCap by remember(vm.syncPolicy) {
        mutableStateOf(vm.syncPolicy.optInt("daily_cap", 12).toString())
    }

    val zipPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (_: SecurityException) {
            // Some providers don't support persistable grants; one-shot read still works.
        }
        vm.importHistoryUri(uri, tree = false)
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (_: SecurityException) {
        }
        vm.importHistoryUri(uri, tree = true)
    }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("设置", style = MaterialTheme.typography.headlineMedium)
        Text("Personal API Key 与 DeepSeek 密钥只保存在本机。", style = MaterialTheme.typography.bodyMedium)

        if (vm.hardHaltMessage != null) {
            Text(vm.hardHaltMessage!!, color = Alert)
            OutlinedButton(onClick = { vm.clearHardHalt() }, modifier = Modifier.fillMaxWidth()) {
                Text("清除 HARD HALT（冷却结束后）")
            }
        }

        Text("导入历史数据", style = MaterialTheme.typography.titleLarge)
        Text(
            "从 Garmin Connect「导出你的数据 / Export Your Data」导入全部历史。" +
                "支持 ZIP，或已解压的文件夹（JSON/CSV）。写入本机归档，不调用佳明 API、不消耗限流。" +
                "可多次导入，按日期/活动 ID 合并。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = {
                zipPicker.launch(
                    arrayOf(
                        "application/zip",
                        "application/x-zip-compressed",
                        "application/octet-stream",
                        "application/json",
                        "text/csv",
                        "*/*",
                    ),
                )
            },
            enabled = !vm.importBusy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (vm.importBusy) "正在导入…" else "导入 ZIP / 单个文件")
        }
        OutlinedButton(
            onClick = { folderPicker.launch(null) },
            enabled = !vm.importBusy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (vm.importBusy) "正在导入…" else "导入解压后的文件夹")
        }
        Text(
            "提示：在 Connect 网页申请导出后，把下载的 ZIP（或解压目录）拷到手机再选。超大包可分多次导入。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Text("账号与密钥", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(displayName, { displayName = it }, label = { Text("配置名称") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            apiKey,
            { apiKey = it },
            label = { Text(if (user?.optBoolean("has_personal_api_key") == true) "Personal API Key（留空则不改；重新粘贴可覆盖）" else "Garmin Personal API Key") },
            modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
        )
        Text("地区（须与创建 Key 的 Connect 站点一致）")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = region == "global", onClick = { region = "global" }, label = { Text("国际区") })
            FilterChip(selected = region == "cn", onClick = { region = "cn" }, label = { Text("中国区") })
        }
        Text("性别（可选）")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = sex == "unknown", onClick = { sex = "unknown" }, label = { Text("未填") })
            FilterChip(selected = sex == "male", onClick = { sex = "male" }, label = { Text("男") })
            FilterChip(selected = sex == "female", onClick = { sex = "female" }, label = { Text("女") })
        }
        OutlinedTextField(age, { age = it }, label = { Text("年龄（可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(hrMax, { hrMax = it }, label = { Text("最大心率（可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Button(
            onClick = {
                vm.saveUser(
                    personalApiKey = apiKey,
                    region = region,
                    displayName = displayName,
                    sex = sex,
                    age = age,
                    hrMax = hrMax,
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("保存配置并设为当前")
        }
        Text(
            "提示：更新已有配置时请重新粘贴 Personal API Key（本机不回显明文）。增量同步受 15 分钟 RateGate 约束。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Text("DeepSeek", style = MaterialTheme.typography.titleLarge)
        Text("状态：${when (vm.deepseekSource) { "file" -> "已保存在本机"; "env" -> "来自环境变量"; else -> "未配置" }}")
        OutlinedTextField(
            deepseek,
            { deepseek = it },
            label = { Text("DeepSeek API Key") },
            modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
        )
        OutlinedTextField(interval, { interval = it }, label = { Text("同步最短间隔（分钟，≥15）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(dailyCap, { dailyCap = it }, label = { Text("每日同步上限") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Button(
            onClick = { vm.saveDeepseek(deepseek, interval, dailyCap) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("保存 DeepSeek 与同步限制")
        }
    }
}
