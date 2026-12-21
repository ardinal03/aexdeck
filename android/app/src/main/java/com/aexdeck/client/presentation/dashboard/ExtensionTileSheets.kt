package com.aexdeck.client.presentation.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DisplaySettings
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Window
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aexdeck.client.data.protocol.AexDeckProtocol
import com.aexdeck.client.domain.model.HostExtensionInfo
import com.aexdeck.client.domain.model.HostExtensionParamField
import com.aexdeck.client.domain.model.HostExtensionTileAction
import com.aexdeck.client.domain.model.MacroTile
import com.aexdeck.client.presentation.apps.NativeAppIconBox
import com.aexdeck.client.presentation.common.AexDeckScrollbarOverlay
import com.aexdeck.client.presentation.theme.AexDeckColors
import com.aexdeck.client.presentation.theme.UbuntuMonoFontFamily
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private val AccentViolet = Color(0xFFA78BFA)
private const val MAX_CUSTOM_TILE_LABEL_LENGTH = 40

internal fun extensionAccentColor(accentKey: String): Color = when (accentKey.trim().lowercase()) {
  "sky" -> AexDeckColors.AccentSky
  "blue" -> AexDeckColors.AccentBlue
  "emerald" -> AexDeckColors.EmeraldConnected
  "amber" -> AexDeckColors.AmberPending
  "rose" -> AexDeckColors.RoseError
  "violet" -> AccentViolet
  else -> AexDeckColors.AccentSky
}

internal fun extensionIconFor(iconKey: String): ImageVector = when (iconKey.trim().lowercase()) {
  "bolt" -> Icons.Rounded.Bolt
  "timer" -> Icons.Rounded.Timer
  "play" -> Icons.Rounded.PlayArrow
  "pause" -> Icons.Rounded.Pause
  "stop" -> Icons.Rounded.Stop
  "video" -> Icons.Rounded.Videocam
  "mic" -> Icons.Rounded.Mic
  "volume" -> Icons.AutoMirrored.Rounded.VolumeUp
  "display" -> Icons.Rounded.DisplaySettings
  "nightlight" -> Icons.Rounded.NightsStay
  "power" -> Icons.Rounded.PowerSettingsNew
  "fan" -> Icons.Rounded.Air
  "battery" -> Icons.Rounded.BatteryChargingFull
  "globe" -> Icons.Rounded.Language
  "terminal" -> Icons.Rounded.Terminal
  "code" -> Icons.Rounded.Code
  "docker" -> Icons.Rounded.Inventory2
  "home" -> Icons.Rounded.Home
  "bell" -> Icons.Rounded.Notifications
  "window" -> Icons.Rounded.Window
  "lock" -> Icons.Rounded.Lock
  "star" -> Icons.Rounded.Star
  "refresh" -> Icons.Rounded.Refresh
  "sync" -> Icons.Rounded.Sync
  "extension" -> Icons.Rounded.Extension
  else -> Icons.Rounded.Extension
}

internal fun parseInitialExtensionParams(
  schema: List<HostExtensionParamField>,
  existingParamsJson: String = "",
): Map<String, String> {
  val existingObj = if (existingParamsJson.isNotBlank()) {
    runCatching { AexDeckProtocol.json.parseToJsonElement(existingParamsJson) as? JsonObject }.getOrNull()
  } else {
    null
  }
  return buildMap {
    for (field in schema) {
      val savedRaw = (existingObj?.get(field.key) as? JsonPrimitive)?.content
      val initial = when (field.type) {
        HostExtensionParamField.TYPE_BOOL -> {
          val raw = savedRaw ?: field.defaultValue
          if (raw.equals("true", ignoreCase = true)) "true" else "false"
        }
        HostExtensionParamField.TYPE_ENUM -> {
          when {
            savedRaw != null && (field.options.isEmpty() || savedRaw in field.options) -> savedRaw
            field.defaultValue.isNotBlank() && (field.options.isEmpty() || field.defaultValue in field.options) ->
              field.defaultValue
            field.required -> field.options.firstOrNull().orEmpty()
            else -> ""
          }
        }
        else -> savedRaw ?: field.defaultValue
      }
      put(field.key, initial)
    }
  }
}

internal fun validateExtensionParams(
  schema: List<HostExtensionParamField>,
  rawValues: Map<String, String>,
): Map<String, String> {
  val errors = LinkedHashMap<String, String>()
  for (field in schema) {
    val raw = rawValues[field.key].orEmpty()
    when (field.type) {
      HostExtensionParamField.TYPE_STRING -> {
        val trimmed = raw.trim()
        val hasUnsafeChars = trimmed.any { ch ->
          Character.isISOControl(ch) || Character.getType(ch) == Character.FORMAT.toInt()
        }
        when {
          field.required && trimmed.isEmpty() -> errors[field.key] = "${field.label} is required"
          hasUnsafeChars -> errors[field.key] = "Contains invalid control characters"
          field.maxLength > 0 && trimmed.length > field.maxLength ->
            errors[field.key] = "Max ${field.maxLength} characters"
        }
      }
      HostExtensionParamField.TYPE_INT -> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
          if (field.required) {
            errors[field.key] = "${field.label} is required"
          }
        } else {
          val parsed = trimmed.toIntOrNull()
          when {
            parsed == null -> errors[field.key] = "Enter a valid whole number"
            field.min != null && parsed < field.min -> errors[field.key] = "Minimum is ${field.min}"
            field.max != null && parsed > field.max -> errors[field.key] = "Maximum is ${field.max}"
          }
        }
      }
      HostExtensionParamField.TYPE_ENUM -> {
        val trimmed = raw.trim()
        when {
          field.required && trimmed.isEmpty() -> errors[field.key] = "Select an option"
          trimmed.isNotEmpty() && field.options.isNotEmpty() && trimmed !in field.options ->
            errors[field.key] = "Invalid selection"
        }
      }
      HostExtensionParamField.TYPE_BOOL -> Unit
    }
  }
  return errors
}

internal fun buildExtensionParamsJson(
  schema: List<HostExtensionParamField>,
  rawValues: Map<String, String>,
): String {
  if (schema.isEmpty()) return ""
  val map = LinkedHashMap<String, JsonElement>()
  for (field in schema) {
    val raw = rawValues[field.key].orEmpty()
    when (field.type) {
      HostExtensionParamField.TYPE_STRING -> {
        val trimmed = raw.trim()
        if (trimmed.isNotEmpty() || field.required) {
          val bounded = if (field.maxLength > 0) trimmed.take(field.maxLength) else trimmed
          map[field.key] = JsonPrimitive(bounded)
        }
      }
      HostExtensionParamField.TYPE_INT -> {
        val parsed = raw.trim().toIntOrNull()
        if (parsed != null) {
          map[field.key] = JsonPrimitive(parsed)
        }
      }
      HostExtensionParamField.TYPE_BOOL -> {
        map[field.key] = JsonPrimitive(raw.equals("true", ignoreCase = true))
      }
      HostExtensionParamField.TYPE_ENUM -> {
        val trimmed = raw.trim()
        if (trimmed.isNotEmpty()) {
          map[field.key] = JsonPrimitive(trimmed)
        }
      }
    }
  }
  return if (map.isEmpty()) {
    ""
  } else {
    AexDeckProtocol.json.encodeToString(JsonObject.serializer(), JsonObject(map))
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtensionTilePickerSheet(
  extensions: List<HostExtensionInfo>,
  iconBytesById: Map<String, ByteArray>,
  onEnsureExtensionIcon: (String) -> Unit,
  onSelectAction: (HostExtensionInfo, HostExtensionTileAction) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val listState = rememberLazyListState()
  val haptics = LocalHapticFeedback.current
  val availableExtensions = remember(extensions) {
    extensions.filter { it.isRunning && it.tileActions.isNotEmpty() }
  }

  LaunchedEffect(availableExtensions) {
    availableExtensions.forEach { ext ->
      if (ext.iconId.startsWith("ext-")) {
        onEnsureExtensionIcon(ext.iconId)
      }
    }
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = AexDeckColors.SlateSurface,
    contentColor = AexDeckColors.TextPrimary,
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 20.dp)
        .padding(bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "Add Extension Tile",
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
          color = AexDeckColors.TextPrimary,
        )
        Text(
          text = "Pin live extension actions directly to your Dashboard grid",
          style = MaterialTheme.typography.bodySmall,
          color = AexDeckColors.TextSecondary,
        )
      }

      if (availableExtensions.isEmpty()) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AexDeckColors.SlateBg)
            .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(16.dp))
            .padding(18.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Icon(
            imageVector = Icons.Rounded.Extension,
            contentDescription = null,
            tint = AexDeckColors.TextMuted,
            modifier = Modifier.size(28.dp),
          )
          Text(
            text = "No pinnable extension actions",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = AexDeckColors.TextPrimary,
          )
          Text(
            text = "Install or enable an AEXDeck v2 extension with tile actions on Ubuntu to pin it here.",
            style = MaterialTheme.typography.bodySmall,
            color = AexDeckColors.TextSecondary,
          )
        }
      } else {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 460.dp),
        ) {
          LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(end = 6.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            availableExtensions.forEach { ext ->
              item(key = "ext-header-${ext.id}") {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                  ) {
                    if (ext.iconId.startsWith("ext-")) {
                      NativeAppIconBox(
                        iconId = ext.iconId,
                        iconBytes = iconBytesById[ext.iconId],
                        fallbackIcon = Icons.Rounded.Extension,
                        contentDescription = ext.name,
                        containerSize = 22.dp,
                        fallbackTint = AexDeckColors.AccentSky,
                        fallbackContainerColor = AexDeckColors.AccentBlue.copy(alpha = 0.16f),
                      )
                    }
                    Text(
                      text = ext.name.uppercase(),
                      style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                      color = AexDeckColors.TextMuted,
                    )
                  }
                  if (ext.version.isNotBlank()) {
                    Text(
                      text = "v${ext.version}",
                      style = MaterialTheme.typography.labelSmall,
                      fontFamily = UbuntuMonoFontFamily,
                      color = AexDeckColors.TextMuted,
                    )
                  }
                }
              }

              items(ext.tileActions, key = { "${ext.id}:${it.action}" }) { action ->
                ExtensionTilePickerRow(
                  extension = ext,
                  action = action,
                  iconBytes = iconBytesById[ext.iconId],
                  onPinClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSelectAction(ext, action)
                  },
                )
              }
            }
          }

          AexDeckScrollbarOverlay(
            listState = listState,
            modifier = Modifier.align(Alignment.CenterEnd),
          )
        }
      }
    }
  }
}

@Composable
private fun ExtensionTilePickerRow(
  extension: HostExtensionInfo,
  action: HostExtensionTileAction,
  iconBytes: ByteArray?,
  onPinClick: () -> Unit,
) {
  val accent = extensionAccentColor(action.accent)
  val useCustomIcon = extension.iconId.startsWith("ext-") && action.icon.isBlank()

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(AexDeckColors.SlateBg)
      .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(16.dp))
      .clickable(onClick = onPinClick)
      .padding(horizontal = 12.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    NativeAppIconBox(
      iconId = if (useCustomIcon) extension.iconId else "",
      iconBytes = if (useCustomIcon) iconBytes else null,
      fallbackIcon = extensionIconFor(action.icon),
      contentDescription = action.label,
      containerSize = 40.dp,
      fallbackTint = accent,
      fallbackContainerColor = accent.copy(alpha = 0.16f),
    )

    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text(
        text = action.label,
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        color = AexDeckColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (action.description.isNotBlank()) {
        Text(
          text = action.description,
          style = MaterialTheme.typography.bodySmall,
          color = AexDeckColors.TextSecondary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        ActionKindBadge(
          label = if (action.isToggle) "Toggle" else "Action",
          color = accent,
        )
        if (action.confirm) {
          ActionKindBadge(
            label = "Confirm",
            color = AexDeckColors.AmberPending,
          )
        }
        if (action.paramsSchema.isNotEmpty()) {
          ActionKindBadge(
            label = "${action.paramsSchema.size} ${if (action.paramsSchema.size == 1) "param" else "params"}",
            color = AexDeckColors.TextSecondary,
          )
        }
      }
    }

    Row(
      modifier = Modifier
        .clip(RoundedCornerShape(10.dp))
        .background(AexDeckColors.AccentBlue.copy(alpha = 0.18f))
        .border(1.dp, AexDeckColors.AccentSky.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
        .clickable(onClick = onPinClick)
        .padding(horizontal = 10.dp, vertical = 7.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Icon(
        imageVector = Icons.Rounded.Add,
        contentDescription = null,
        tint = AexDeckColors.AccentSky,
        modifier = Modifier.size(14.dp),
      )
      Text(
        text = "Pin",
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
        color = AexDeckColors.AccentSky,
      )
    }
  }
}

@Composable
private fun ActionKindBadge(
  label: String,
  color: Color,
) {
  Text(
    text = label,
    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
    color = color,
    modifier = Modifier
      .clip(CircleShape)
      .background(color.copy(alpha = 0.14f))
      .padding(horizontal = 7.dp, vertical = 2.dp),
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DynamicParamFormSheet(
  extension: HostExtensionInfo,
  action: HostExtensionTileAction,
  existingTile: MacroTile? = null,
  onSave: (title: String, paramsJson: String) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val scrollState = rememberScrollState()
  val haptics = LocalHapticFeedback.current
  val isEditing = existingTile != null

  var customLabel by remember(extension.id, action.action, existingTile?.id) {
    mutableStateOf(existingTile?.title ?: action.label)
  }
  val fieldValues = remember(extension.id, action.action, existingTile?.id) {
    mutableStateMapOf<String, String>().apply {
      putAll(parseInitialExtensionParams(action.paramsSchema, existingTile?.paramsJson.orEmpty()))
    }
  }

  val validationErrors = validateExtensionParams(action.paramsSchema, fieldValues)
  val canSave = validationErrors.isEmpty()

  val textFieldColors = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = AexDeckColors.AccentSky,
    unfocusedBorderColor = AexDeckColors.SlateBorder,
    errorBorderColor = AexDeckColors.RoseError,
    focusedLabelColor = AexDeckColors.AccentSky,
    unfocusedLabelColor = AexDeckColors.TextSecondary,
    cursorColor = AexDeckColors.AccentSky,
    focusedTextColor = AexDeckColors.TextPrimary,
    unfocusedTextColor = AexDeckColors.TextPrimary,
    focusedContainerColor = AexDeckColors.SlateBg,
    unfocusedContainerColor = AexDeckColors.SlateBg,
  )

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = AexDeckColors.SlateSurface,
    contentColor = AexDeckColors.TextPrimary,
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 560.dp),
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .verticalScroll(scrollState)
          .navigationBarsPadding()
          .padding(horizontal = 22.dp)
          .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = if (isEditing) "Edit ${action.label}" else "Configure ${action.label}",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = AexDeckColors.TextPrimary,
          )
          Text(
            text = extension.name,
            style = MaterialTheme.typography.labelSmall,
            color = AexDeckColors.TextSecondary,
          )
        }

        OutlinedTextField(
          value = customLabel,
          onValueChange = { customLabel = it.take(MAX_CUSTOM_TILE_LABEL_LENGTH) },
          label = { Text("Tile Label (optional)") },
          placeholder = { Text(action.label, color = AexDeckColors.TextMuted) },
          singleLine = true,
          colors = textFieldColors,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth(),
        )

        action.paramsSchema.forEach { field ->
          val currentVal = fieldValues[field.key].orEmpty()
          val fieldError = validationErrors[field.key]
          when (field.type) {
            HostExtensionParamField.TYPE_BOOL -> {
              val checked = currentVal.equals("true", ignoreCase = true)
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(14.dp))
                  .background(AexDeckColors.SlateBg)
                  .border(1.dp, AexDeckColors.SlateBorder, RoundedCornerShape(14.dp))
                  .clickable {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    fieldValues[field.key] = if (checked) "false" else "true"
                  }
                  .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = field.label,
                  style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                  color = AexDeckColors.TextPrimary,
                  modifier = Modifier.weight(1f),
                )
                Switch(
                  checked = checked,
                  onCheckedChange = { enabled ->
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    fieldValues[field.key] = if (enabled) "true" else "false"
                  },
                  colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = AexDeckColors.AccentBlue,
                    uncheckedThumbColor = AexDeckColors.TextSecondary,
                    uncheckedTrackColor = AexDeckColors.SlateSurface,
                    uncheckedBorderColor = AexDeckColors.SlateBorder,
                  ),
                )
              }
            }

            HostExtensionParamField.TYPE_ENUM -> {
              Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Text(
                  text = if (field.required) "${field.label} *" else field.label,
                  style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                  color = AexDeckColors.TextSecondary,
                )
                LazyRow(
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  items(field.options, key = { it }) { option ->
                    val selected = currentVal == option
                    FilterChip(
                      selected = selected,
                      onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        fieldValues[field.key] = if (selected && !field.required) "" else option
                      },
                      label = {
                        Text(
                          text = option,
                          style = MaterialTheme.typography.labelMedium,
                        )
                      },
                      colors = FilterChipDefaults.filterChipColors(
                        containerColor = AexDeckColors.SlateBg,
                        labelColor = AexDeckColors.TextSecondary,
                        selectedContainerColor = AexDeckColors.AccentBlue.copy(alpha = 0.22f),
                        selectedLabelColor = AexDeckColors.AccentSky,
                      ),
                      border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = selected,
                        borderColor = AexDeckColors.SlateBorder,
                        selectedBorderColor = AexDeckColors.AccentSky.copy(alpha = 0.65f),
                      ),
                    )
                  }
                }
                if (fieldError != null) {
                  Text(
                    text = fieldError,
                    style = MaterialTheme.typography.labelSmall,
                    color = AexDeckColors.RoseError,
                  )
                }
              }
            }

            HostExtensionParamField.TYPE_INT -> {
              val rangeHint = when {
                field.min != null && field.max != null -> "Range: ${field.min}–${field.max}"
                field.min != null -> "Min: ${field.min}"
                field.max != null -> "Max: ${field.max}"
                else -> ""
              }
              OutlinedTextField(
                value = currentVal,
                onValueChange = { next ->
                  val filtered = next.filterIndexed { idx, ch ->
                    ch.isDigit() || (ch == '-' && idx == 0)
                  }
                  fieldValues[field.key] = filtered.take(12)
                },
                label = { Text(if (field.required) "${field.label} *" else field.label) },
                placeholder = {
                  val hint = field.placeholder.ifBlank { rangeHint }
                  if (hint.isNotEmpty()) {
                    Text(hint, color = AexDeckColors.TextMuted)
                  }
                },
                supportingText = {
                  val helper = fieldError ?: rangeHint
                  if (helper.isNotEmpty()) {
                    Text(
                      text = helper,
                      color = if (fieldError != null) AexDeckColors.RoseError else AexDeckColors.TextMuted,
                    )
                  }
                },
                isError = fieldError != null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                colors = textFieldColors,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
              )
            }

            else -> {
              OutlinedTextField(
                value = currentVal,
                onValueChange = { next ->
                  fieldValues[field.key] = if (field.maxLength > 0) next.take(field.maxLength) else next
                },
                label = { Text(if (field.required) "${field.label} *" else field.label) },
                placeholder = {
                  if (field.placeholder.isNotBlank()) {
                    Text(field.placeholder, color = AexDeckColors.TextMuted)
                  }
                },
                supportingText = {
                  val helper = fieldError ?: if (field.maxLength > 0) {
                    "${currentVal.length}/${field.maxLength}"
                  } else {
                    ""
                  }
                  if (helper.isNotEmpty()) {
                    Text(
                      text = helper,
                      color = if (fieldError != null) AexDeckColors.RoseError else AexDeckColors.TextMuted,
                    )
                  }
                },
                isError = fieldError != null,
                singleLine = true,
                colors = textFieldColors,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
              )
            }
          }
        }

        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          TextButton(
            onClick = onDismiss,
            modifier = Modifier.weight(1f),
          ) {
            Text("Cancel", color = AexDeckColors.TextSecondary)
          }
          Button(
            onClick = {
              val resolvedTitle = customLabel.trim().ifBlank { action.label }
              val paramsJson = buildExtensionParamsJson(action.paramsSchema, fieldValues)
              onSave(resolvedTitle, paramsJson)
            },
            enabled = canSave,
            colors = ButtonDefaults.buttonColors(
              containerColor = AexDeckColors.AccentBlue,
              contentColor = Color.White,
              disabledContainerColor = AexDeckColors.SlateBg,
              disabledContentColor = AexDeckColors.TextMuted,
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1.4f),
          ) {
            Text(
              text = if (isEditing) "Save Changes" else "Save & Pin",
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            )
          }
        }
      }

      AexDeckScrollbarOverlay(
        scrollState = scrollState,
        modifier = Modifier.align(Alignment.CenterEnd),
      )
    }
  }
}

@Composable
fun ExtensionTileConfirmDialog(
  tile: MacroTile,
  isExecuting: Boolean,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  val accent = extensionAccentColor(tile.accentKey)
  AlertDialog(
    onDismissRequest = { if (!isExecuting) onDismiss() },
    containerColor = AexDeckColors.SlateSurface,
    titleContentColor = AexDeckColors.TextPrimary,
    textContentColor = AexDeckColors.TextSecondary,
    title = {
      Text(
        text = tile.confirmTitle.ifBlank { "Run ${tile.title}?" },
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
      )
    },
    text = {
      Text(
        text = tile.confirmBody.ifBlank {
          "Run \"${tile.title}\" on your Ubuntu host?"
        },
        style = MaterialTheme.typography.bodyMedium,
      )
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        enabled = !isExecuting,
      ) {
        Text("Cancel", color = AexDeckColors.TextSecondary)
      }
    },
    confirmButton = {
      Button(
        onClick = onConfirm,
        enabled = !isExecuting,
        colors = ButtonDefaults.buttonColors(
          containerColor = accent,
          contentColor = Color.White,
        ),
        shape = RoundedCornerShape(12.dp),
      ) {
        if (isExecuting) {
          CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
            color = Color.White,
          )
          Spacer(modifier = Modifier.size(8.dp))
        }
        Text(
          text = "Run",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        )
      }
    },
  )
}
