package com.lighthop.app.ui.rules

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lighthop.app.core.rules.ImportPreview
import com.lighthop.app.core.rules.ImportResult
import com.lighthop.app.data.repository.ImportCommitResult
import com.lighthop.app.data.repository.RuntimeSnapshot
import com.lighthop.app.ui.AppViewModel
import com.lighthop.app.ui.components.DialogBody
import com.lighthop.app.ui.components.DialogTitle
import com.lighthop.app.ui.components.LhDialog
import com.lighthop.app.ui.components.LhField
import com.lighthop.app.ui.components.LhTopBar
import com.lighthop.app.ui.components.PrimaryButton
import com.lighthop.app.ui.components.SecondaryButton
import com.lighthop.app.ui.components.SectionHeader
import com.lighthop.app.ui.theme.LightHopPalette

private fun sampleJson(snapshot: RuntimeSnapshot, approved: Set<String>): String {
    val pkg = approved.firstOrNull() ?: snapshot.catalog.apps.firstOrNull()?.packageName ?: "com.example.app"
    return """
{
  "version": 1,
  "rules": [
    {
      "id": "demo_example",
      "packageName": "$pkg",
      "name": "示例跳过",
      "enabled": false,
      "activity": ".SplashActivity",
      "match": {
        "viewId": "$pkg:id/skip",
        "type": "Button",
        "region": "TOP_RIGHT"
      },
      "timeoutMs": 5000,
      "action": "CLICK"
    }
  ]
}
""".trimIndent()
}

@Composable
fun ImportRoute(
    vm: AppViewModel,
    onImported: () -> Unit,
    onBack: () -> Unit
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    var json by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<ImportPreview?>(null) }
    var commitError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightHopPalette.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LhTopBar(title = "离线导入规则", onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(6.dp))

            SectionHeader(title = "粘贴 JSON")
            LhField(
                value = json,
                onValueChange = { json = it; error = null },
                placeholder = "在此输入轻跃规则 JSON…",
                singleLine = false,
                modifier = Modifier.heightIn(min = 190.dp),
                testTag = "import_json"
            )
            Text(
                text = "仅支持固定字段的规则 JSON。整批校验通过后导入，新规则默认关闭。相同 ID 不覆盖；拒绝文字、描述、脚本与越权目标。",
                color = LightHopPalette.Muted,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(top = 8.dp)
            )

            if (error != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = error!!,
                    color = Color(0xFFFF7A7A),
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            }

            Spacer(Modifier.height(14.dp))
            PrimaryButton(text = "校验并预览", onClick = {
                error = null
                when (val result = vm.previewImport(json)) {
                    is ImportResult.Ready -> {
                        commitError = null
                        preview = result.preview
                    }
                    is ImportResult.Rejected -> {
                        preview = null
                        error = result.message
                    }
                }
            })
            Spacer(Modifier.height(10.dp))
            SecondaryButton(text = "填入示例", onClick = {
                json = sampleJson(snapshot, vm.allowedPackages(snapshot))
                error = null
                preview = null
            })
            Text(
                text = "仅接收你主动输入的 JSON。不访问文件或剪贴板，不导出到公共目录。",
                color = LightHopPalette.Muted,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(top = 10.dp)
            )
            Spacer(Modifier.height(24.dp))
        }
    }

    val pending = preview
    if (pending != null) {
        LhDialog(onDismiss = { preview = null }) {
            DialogTitle("确认导入 ${pending.ruleCount} 条规则？")
            DialogBody("涉及 ${pending.appNames.joinToString("、")}。导入后全部关闭，不会授予应用点击权限。")
            if (commitError != null) {
                Text(
                    text = commitError!!,
                    color = Color(0xFFFF7A7A),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            PrimaryButton(text = "确认导入", onClick = {
                commitError = null
                vm.commitImport(pending) { result ->
                    when (result) {
                        ImportCommitResult.Imported -> {
                            preview = null
                            json = ""
                            vm.toast("已导入 ${pending.ruleCount} 条，请手动开启")
                            onImported()
                        }
                        is ImportCommitResult.Rejected -> commitError = result.message
                    }
                }
            })
            Spacer(Modifier.height(6.dp))
            SecondaryButton(text = "取消", onClick = { preview = null })
        }
    }
}
