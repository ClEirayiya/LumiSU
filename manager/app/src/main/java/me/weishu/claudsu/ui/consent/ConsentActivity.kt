package me.weishu.claudsu.ui.consent

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import me.weishu.claudsu.ui.component.material.ExpressiveTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import me.weishu.claudsu.data.scriptreview.ScriptReviewRepository
import me.weishu.claudsu.ui.screen.scriptreview.ScriptReviewTheme
import me.weishu.claudsu.R
import me.weishu.claudsu.data.consent.ConsentRepository
import me.weishu.claudsu.data.consent.ConsentRequest
import me.weishu.claudsu.ui.component.material.ExpressiveTextButton
import me.weishu.claudsu.ui.component.material.ExpressiveButton

/**
 * The confirmation card for one pending partition access: a read or a write.
 *
 * It deliberately does not decide anything on its own: the command is already blocked
 * in `csud`, and this screen only writes the answer down. Closing it without answering
 * is the same as refusing — the daemon times out and reports that nothing was written.
 */
class ConsentActivity : ComponentActivity() {
    private var answering by mutableStateOf(false)
    private var requestId by mutableStateOf<String?>(null)

    companion object {
        private const val EXTRA_ID = "request_id"

        fun intent(context: Context, id: String): Intent =
            Intent(context, ConsentActivity::class.java)
                .putExtra(EXTRA_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestId = intent.getStringExtra(EXTRA_ID)
        if (requestId.isNullOrBlank()) {
            finish()
            return
        }
        setContent {
            val id = requestId.orEmpty()
            ScriptReviewTheme {
                var directConfirm by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    try { directConfirm = ScriptReviewRepository.shared.config().directConfirm }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { directConfirm = false }
                }
                var loaded by remember(id) { mutableStateOf(false) }
                val request by produceState<ConsentRequest?>(initialValue = null, key1 = id) {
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
                            ConsentCard(request!!, directConfirm, answering) { word -> answer(id, word) }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        requestId = intent.getStringExtra(EXTRA_ID)
        if (requestId.isNullOrBlank()) finish()
    }

    private fun answer(id: String, word: String) {
        if (answering) return
        answering = true
        lifecycleScope.launch {
            // Closing the card after a write that never happened would look like consent
            // was recorded. Keep it up and say what went wrong instead.
            val recorded = try { ConsentRepository.answer(id, word) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { false }
                finally { answering = false }
            if (recorded) {
                if (requestId == id) finish()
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
private fun ConsentCard(request: ConsentRequest, directConfirm: Boolean, busy: Boolean, onAnswer: (String) -> Unit) {
    var typed by rememberSaveable(request.id) { mutableStateOf("") }
    // A fatal partition is the one where a misread card costs the device, so the name has
    // to be typed out. Everything else is one tap.
    val canAllow = !busy && (!request.fatal || directConfirm || typed.trim() == request.confirmationToken)
    val unknown = stringResource(R.string.script_review_unknown)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(if (request.readOnly) R.string.consent_title_read else R.string.consent_title),
            style = MaterialTheme.typography.headlineSmall,
            color = tierColor(request.tier),
        )
        Text(
            text = "${tierLabel(request.tier)} · ${request.target.ifBlank { unknown }}",
            style = MaterialTheme.typography.titleMedium,
            color = tierColor(request.tier),
        )

        Field(stringResource(R.string.consent_command), request.command, mono = true)
        Field(stringResource(R.string.consent_target), request.device.takeUnless { it.isBlank() || it == "?" } ?: request.target.ifBlank { unknown })
        Field(stringResource(R.string.consent_range), when {
            request.offset != null && request.length != null -> stringResource(R.string.script_review_offset_length, request.offset, request.length)
            request.offset != null -> stringResource(R.string.script_review_offset_only, request.offset)
            request.length != null -> stringResource(R.string.script_review_length_only, request.length)
            else -> unknown
        })
        Field(
            stringResource(R.string.consent_source),
            request.source.ifEmpty { stringResource(R.string.consent_unknown) },
        )
        Field(stringResource(R.string.consent_impact), request.impact.ifBlank { unknown })
        Field(stringResource(R.string.consent_reason), request.reason.ifBlank { unknown })

        Text(
            text = stringResource(
                if (request.readOnly) R.string.consent_timeout_read else R.string.consent_timeout,
                request.timeoutSeconds,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (request.fatal && !directConfirm) {
            ExpressiveTextField(
                value = typed,
                onValueChange = { typed = it },
                singleLine = true,
                label = stringResource(R.string.consent_typed_label, request.confirmationToken),
                enabled = !busy,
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
            ExpressiveTextButton(text = stringResource(R.string.consent_deny), onClick = { onAnswer("deny") }, enabled = !busy, modifier = Modifier.weight(1f), maxLines = 1)
            ExpressiveButton(
                text = stringResource(R.string.consent_allow_once),
                onClick = { onAnswer("allow") },
                enabled = canAllow,
                modifier = Modifier.weight(1f),
            )
        }
        ExpressiveTextButton(text = stringResource(R.string.consent_allow_session), onClick = { onAnswer("session") }, enabled = canAllow, modifier = Modifier.fillMaxWidth(), maxLines = 1)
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
