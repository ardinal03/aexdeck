package com.aexdeck.client.presentation.common

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aexdeck.client.presentation.theme.AexDeckColors

@Composable
fun LockScreenConfirmationDialog(
  isExecuting: Boolean,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = { if (!isExecuting) onDismiss() },
    containerColor = AexDeckColors.SlateSurface,
    titleContentColor = AexDeckColors.TextPrimary,
    textContentColor = AexDeckColors.TextSecondary,
    title = {
      Text(
        text = "Lock Ubuntu screen?",
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
      )
    },
    text = {
      Text(
        text = "Your desktop session will lock immediately. You will need your Ubuntu password to unlock.",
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
          containerColor = AexDeckColors.AccentSky,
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
          text = "Lock",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        )
      }
    },
  )
}
