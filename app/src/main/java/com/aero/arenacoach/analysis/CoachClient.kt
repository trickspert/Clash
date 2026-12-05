package com.aero.arenacoach.analysis

import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.errors.PaymentRequiredException
import com.anthropic.errors.OverloadedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.AnthropicIoException
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaBase64ImageSource
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaImageBlockParam
import com.anthropic.models.beta.messages.BetaJsonOutputFormat
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaTextBlockParam
import com.anthropic.models.beta.messages.MessageCreateParams
import com.aero.arenacoach.record.RecordMath
import java.time.Duration
import java.util.Base64

class CoachException(message: String) : Exception(message)

/**
 * Sends the sampled frames to Claude and gets back a structured coaching report.
 * Runs after the match only; it never interacts with the game.
 */
class CoachClient(private val apiKey: String) {

    companion object {
        const val MODEL = "claude-opus-5-5"

        val SYSTEM_PROMPT = """
            You are an expert coach for a real-time card-battle strategy game played on a phone: two players,
            three-lane-style arena split by a river with two bridges, each side has two side towers and one king tower,
            players spend elixir (max 10) to deploy troops, buildings and spells from an 8-card deck with 4 cards in hand.

            You receive still frames from a screen recording of ONE finished match, in time order, each labelled with
            its index and timestamp. Some frames sit next to a moment the player marked as a mistake; look at those closely.
            The player's own side is the bottom half of the screen.

            Your job: explain after the fact what the player could have done better, especially on DEFENSE
            (what to place, which tile/area, how far from the tower or river, and when) and on elixir trades.

            Rules:
            - Base every claim on what is visible in the frames. Name cards only when you can read or recognise them;
              otherwise describe the unit ("a heavy tank", "a swarm"). Never invent events between frames.
            - Placement advice must be concrete: e.g. "centre, 3 tiles below the river, 1 tile left of the middle line",
              "in front of the king tower to pull it to the middle", "behind the tank at the bridge".
            - Use the player's deck (given below) for answers. If a better answer needs a card they do not run, say so.
            - key_moments: 3 to 8 items, worst first. frame_index must be the index of the frame that shows the moment.
            - defense_plan: one entry per opponent threat you actually saw.
            - top_tips: 3 to 5 short, actionable habits.
            - confidence_notes: say what you could not see well (blurry frames, gaps between frames, unreadable cards).
            Keep each text field short: 1 to 3 sentences.
        """.trimIndent()
    }

    private val client = AnthropicOkHttpClient.builder()
        .apiKey(apiKey)
        .timeout(Duration.ofMinutes(8))
        .build()

    fun analyze(frames: List<ExtractedFrame>, deck: String, notes: String, durationSec: Double): String {
        if (frames.isEmpty()) throw CoachException("No frames could be extracted from the video.")
        val params = buildParams(frames, deck, notes, durationSec)
        val response = try {
            client.beta().messages().create(params)
        } catch (e: UnauthorizedException) {
            throw CoachException("The API key was rejected. Check it in Settings.")
        } catch (e: PaymentRequiredException) {
            throw CoachException("Your Anthropic account has no credit left. Add credit in the Console.")
        } catch (e: OverloadedException) {
            throw CoachException("The API is overloaded right now. Try again in a few minutes.")
        } catch (e: RateLimitException) {
            throw CoachException("Rate limited by the API. Wait a minute and try again.")
        } catch (e: AnthropicServiceException) {
            throw CoachException("API error ${e.statusCode()}: ${e.message}")
        } catch (e: AnthropicIoException) {
            throw CoachException("Network error: ${e.message}")
        }

        val stop = response.stopReason().orElse(null)
        if (stop == BetaStopReason.REFUSAL) {
            val why = response.stopDetails().flatMap { it.explanation() }.orElse("no details")
            throw CoachException("The model declined this request ($why).")
        }
        if (stop == BetaStopReason.MAX_TOKENS) throw CoachException("The report was cut off. Try fewer frames.")

        val json = response.content().mapNotNull { b -> b.text().map { it.text() }.orElse(null) }.joinToString("")
        if (json.isBlank()) throw CoachException("The model returned no report.")
        // Validate before saving so a broken report never reaches the UI.
        runCatching { Report.parse(json) }.onFailure { throw CoachException("Could not read the report: ${it.message}") }
        return json
    }

    fun close() = client.close()
}

/** Builds the request. Separate from the network call so it can be checked in unit tests. */
internal fun buildParams(frames: List<ExtractedFrame>, deck: String, notes: String, durationSec: Double): MessageCreateParams {
        val blocks = ArrayList<BetaContentBlockParam>()
        fun text(s: String) = blocks.add(BetaContentBlockParam.ofText(BetaTextBlockParam.builder().text(s).build()))

        text(
            buildString {
                appendLine("Match length: ${RecordMath.formatClock(durationSec)} (${frames.size} frames below).")
                appendLine("Player's deck: ${deck.ifBlank { "not given - infer from the card hand at the bottom of the frames" }}")
                if (notes.isNotBlank()) appendLine("Player's notes: $notes")
            }
        )
        val enc = Base64.getEncoder()
        for (f in frames) {
            val mark = if (f.nearMark) " - NEAR A MOMENT THE PLAYER MARKED" else ""
            text("Frame ${f.index} at ${RecordMath.formatClock(f.timeSec)} (t=${"%.1f".format(f.timeSec)}s)$mark")
            blocks.add(
                BetaContentBlockParam.ofImage(
                    BetaImageBlockParam.builder()
                        .source(
                            BetaBase64ImageSource.builder()
                                .mediaType(BetaBase64ImageSource.MediaType.IMAGE_JPEG)
                                .data(enc.encodeToString(f.file.readBytes()))
                                .build()
                        )
                        .build()
                )
            )
        }
        text("Write the coaching report for this match.")

        val schema = BetaJsonOutputFormat.Schema.builder().apply {
            Report.SCHEMA.forEach { (k, v) -> putAdditionalProperty(k, JsonValue.from(v)) }
        }.build()

        return MessageCreateParams.builder()
            .model(CoachClient.MODEL)
            .maxTokens(16000L)
            .system(CoachClient.SYSTEM_PROMPT)
            .outputConfig(
                BetaOutputConfig.builder()
                    .effort(BetaOutputConfig.Effort.HIGH)
                    .format(BetaJsonOutputFormat.builder().schema(schema).build())
                    .build()
            )
            // Server-side fallback if the main model declines the request.
            .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
            .fallbacksDefault()
            .addUserMessageOfContentBlockParams(blocks)
            .build()
}
