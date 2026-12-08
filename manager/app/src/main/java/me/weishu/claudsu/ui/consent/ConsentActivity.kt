package me.weishu.claudsu.ui.consent

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import me.weishu.claudsu.R
import me.weishu.claudsu.data.consent.ConsentRepository
import me.weishu.claudsu.data.consent.ConsentRequest

/**
 * The confirmation card for one pending partition write.
 *
 * It deliberately does not decide anything on its own: the command is already blocked
 * in `csud`, and this screen only writes the answer down. Closing it without answering
 * is the same as refusing — the daemon times out and reports that nothing was written.
 */
class ConsentActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_ID = "request_id"

        fun intent(context: Context, id: String): Intent =
            Intent(context, ConsentActivity::class.java)
                .putExtra(EXTRA_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA_ID)
        if (id == null) {
            finish()
            return
        }
        setContent {
            MaterialTheme(
                colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(),
            ) {
                var loaded by remember { mutableStateOf(false) }
                val request by produceState<ConsentRequest?>(initialValue = null) {
                    value = ConsentRepository.find(id)
                    loaded = true
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .padding(horizontal = 16.dp, vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        !loaded -> CircularProgressIndicator()
                        request == null -> LaunchedEffect(Unit) { finish() }
                        else -> Surface(
                            shape = RoundedCornerShape(28.dp),
                            color = MaterialTheme.colorScheme.surface,
                            tonalElevation = 3.dp,
                            shadowElevation = 12.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            ConsentCard(request!!) { word -> answer(id, word) }
                        }
                    }
                }
            }
        }
    }

    private fun answer(id: String, word: String) {
        lifecycleScope.launch {
            // Closing the card after a write that never happened would look like consent
            // was recorded. Keep it up and say what went wrong instead.
            val recorded = ConsentRepository.answer(id, word)
            if (recorded) {
                finish()
            } else {
                Toast.makeText(
                    this@ConsentActivity,
                    getString(R.string.consent_answer_failed),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }
}

@Composable
private fun ConsentCard(request: ConsentRequest, onAnswer: (String) -> Unit) {
    var typed by remember { mutableStateOf("") }
    // A fatal partition is the one where a misread card costs the device, so the name has
    // to be typed out. Everything else is one tap.
    val canAllow = !request.fatal || typed.trim() == request.target

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.consent_title),
            style = MaterialTheme.typography.headlineSmall,
            color = tierColor(request.tier),
        )
        Text(
            text = "${tierLabel(request.tier)} · ${request.target}",
            style = MaterialTheme.typography.titleMedium,
            color = tierColor(request.tier),
        )

        Field(stringResource(R.string.consent_command), request.command, mono = true)
        Field(stringResource(R.string.consent_target), request.device.ifEmpty { request.target })
        Field(stringResource(R.string.consent_range), request.range)
        Field(
            stringResource(R.string.consent_source),
            request.source.ifEmpty { stringResource(R.string.consent_unknown) },
        )
        Field(stringResource(R.string.consent_impact), request.impact)
        Field(stringResource(R.string.consent_reason), request.reason)

        Text(
            text = stringResource(R.string.consent_timeout, request.timeoutSeconds),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (request.fatal) {
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                singleLine = true,
                label = { Text(stringResource(R.string.consent_typed_label, request.target)) },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Three buttons in one row wrapped every label in the middle of a word. The two
        // that answer this one request share a row; the standing permission gets its own,
        // because it outlives the card.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = { onAnswer("deny") }, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.consent_deny), maxLines = 1)
            }
            Button(
                onClick = { onAnswer("allow") },
                enabled = canAllow,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.consent_allow_once), maxLines = 1)
            }
        }
        TextButton(
            onClick = { onAnswer("session") },
            enabled = canAllow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.consent_allow_session), maxLines = 1)
        }
    }
}

@Composable
private fun Field(label: String, value: String, mono: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            modifier = Modifier.width(88.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = if (mono) {
                MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
            } else {
                MaterialTheme.typography.bodyMedium
            },
            fontWeight = if (mono) FontWeight.Normal else FontWeight.Medium,
        )
    }
}

@Composable
private fun tierLabel(tier: String): String = when (tier) {
    "T0" -> stringResource(R.string.consent_tier_fatal)
    "T1" -> stringResource(R.string.consent_tier_system)
    "T2" -> stringResource(R.string.consent_tier_data)
    else -> stringResource(R.string.consent_tier_other)
}

private fun tierColor(tier: String): Color = when (tier) {
    "T0" -> Color(0xFFD32F2F)
    "T1" -> Color(0xFFEF6C00)
    "T2" -> Color(0xFFF9A825)
    else -> Color(0xFF1565C0)
}
