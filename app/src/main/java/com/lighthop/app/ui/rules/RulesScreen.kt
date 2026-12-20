@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.lighthop.app.ui.rules

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.rules.BuiltinRuleSpec
import com.lighthop.app.core.rules.regionSummary
import com.lighthop.app.data.local.RuleEntity
import com.lighthop.app.ui.AppViewModel
import com.lighthop.app.ui.components.EmptyState
import com.lighthop.app.ui.components.LhChip
import com.lighthop.app.ui.components.LhListCard
import com.lighthop.app.ui.components.LhTopBar
import com.lighthop.app.ui.components.RowDivider
import com.lighthop.app.ui.components.RuleRowItem
import com.lighthop.app.ui.label
import com.lighthop.app.ui.regionSet
import com.lighthop.app.ui.sourceKind
import com.lighthop.app.ui.theme.LightHopPalette

@Composable
fun RulesRoute(
    vm: AppViewModel,
    onOpenEditor: (ruleId: String?, packageName: String?) -> Unit,
    onOpenImport: () -> Unit
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()
    var kind by rememberSaveable { mutableIntStateOf(0) }

    val customRows = rules.filter { it.source != RuleSource.BUILTIN.name }
    val builtinSpecs = snapshot.catalog.rules
    val rulesById = rules.associateBy { it.id }
    val enabledCount = rules.count { it.enabled }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightHopPalette.Background)
            .statusBarsPadding()
    ) {
        LhTopBar(
            title = "规则管理",
            actions = {
                IconButton(onClick = onOpenImport) {
                    Icon(Icons.Filled.Download, contentDescription = "离线导入规则", tint = LightHopPalette.Text)
                }
                IconButton(onClick = { onOpenEditor(null, null) }) {
                    Icon(Icons.Filled.Add, contentDescription = "新增规则", tint = LightHopPalette.Primary)
                }
            }
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(6.dp))

            LhListCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(LightHopPalette.Tint)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "$enabledCount 条规则已启用",
                            color = LightHopPalette.Text,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(text = "仅对已开启的应用生效", color = LightHopPalette.Muted, fontSize = 12.5.sp)
                    }
                    Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ListAlt,
                            contentDescription = null,
                            tint = LightHopPalette.AccentText,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LhChip(text = "自定义 ${customRows.size}", selected = kind == 0, onClick = { kind = 0 })
                LhChip(text = "预设 ${builtinSpecs.size}", selected = kind == 1, onClick = { kind = 1 })
            }
            Spacer(Modifier.height(12.dp))

            if (kind == 0) {
                if (customRows.isEmpty()) {
                    EmptyState(text = "暂无自定义规则")
                } else {
                    LhListCard {
                        customRows.forEachIndexed { index, entity ->
                            if (index > 0) RowDivider()
                            val appName = snapshot.catalog.displayName(entity.packageName)
                            RuleRowItem(
                                entity = entity,
                                preset = snapshot.apps[entity.packageName]?.preset ?: snapshot.catalog.app(entity.packageName),
                                subtitle = "$appName · ${entity.sourceKind().label()} · ${regionSummary(entity.regionSet())}",
                                onToggle = { checked -> vm.setRuleEnabled(entity.id, checked) },
                                onClick = { onOpenEditor(entity.id, null) }
                            )
                        }
                    }
                }
            } else {
                if (builtinSpecs.isEmpty()) {
                    EmptyState(text = "此版本未内置预设规则")
                } else {
                    LhListCard {
                        builtinSpecs.forEachIndexed { index, spec ->
                            if (index > 0) RowDivider()
                            val entity = rulesById[spec.id] ?: spec.toDisplayEntity()
                            RuleRowItem(
                                entity = entity,
                                preset = snapshot.apps[spec.packageName]?.preset ?: snapshot.catalog.app(spec.packageName),
                                subtitle = "${spec.appName} · ${regionSummary(spec.regions)}",
                                onToggle = { checked -> vm.setRuleEnabled(entity.id, checked) },
                                onClick = { onOpenEditor(spec.id, null) }
                            )
                        }
                    }
                }
            }

            Text(
                text = "内置规则优先。通用识别须逐个应用预览确认。",
                color = LightHopPalette.Muted,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(top = 10.dp)
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

internal fun BuiltinRuleSpec.toDisplayEntity(): RuleEntity = RuleEntity(
    id = id,
    packageName = packageName,
    name = name,
    source = RuleSource.BUILTIN.name,
    enabled = true,
    activity = activity,
    viewId = viewId,
    controlType = type.name,
    regions = com.lighthop.app.data.repository.ConfigRepository.encodeRegions(regions),
    timeoutMs = timeoutMs
)
