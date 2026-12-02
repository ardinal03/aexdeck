package com.ubuntucontrolpanel.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ubuntucontrolpanel.core.designsystem.theme.AccentGreen
import com.ubuntucontrolpanel.core.designsystem.theme.AccentRed
import com.ubuntucontrolpanel.core.designsystem.theme.AccentYellow
import com.ubuntucontrolpanel.core.designsystem.theme.DarkBorder
import com.ubuntucontrolpanel.core.designsystem.theme.DarkSurface
import com.ubuntucontrolpanel.core.designsystem.theme.TextMuted
import com.ubuntucontrolpanel.core.designsystem.theme.TextPrimary
import com.ubuntucontrolpanel.core.designsystem.theme.TextSecondary

@Composable
fun MetricCard(
    title: String,
    percent: Double,
    subtitle: String,
    extraDetail: String? = null,
    modifier: Modifier = Modifier
) {
    val progressColor = when {
        percent > 85.0 -> AccentRed
        percent > 65.0 -> AccentYellow
        else -> AccentGreen
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(DarkSurface)
            .border(1.dp, DarkBorder, RoundedCornerShape(12.dp))
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = TextPrimary
            )
            Text(
                text = String.format("%.1f%%", percent),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = progressColor,
                fontSize = 22.sp
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        LinearProgressIndicator(
            progress = { (percent / 100.0).coerceIn(0.0, 1.0).toFloat() },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = progressColor,
            trackColor = DarkBorder
        )

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
            if (extraDetail != null) {
                Text(
                    text = extraDetail,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted
                )
            }
        }
    }
}
