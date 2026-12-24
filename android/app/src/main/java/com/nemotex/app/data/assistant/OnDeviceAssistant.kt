package com.nemotex.app.data.assistant

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.nemotex.app.data.remote.AssistantMessageDto

/** Availability of the on-device model (Gemini Nano through ML Kit). */
enum class OnDeviceStatus { AVAILABLE, DOWNLOADABLE, DOWNLOADING, UNAVAILABLE }

/**
 * On-device AI. The assistant uses it when the server assistant is off,
 * when the server cannot be reached, or when the user picks "On device".
 * Text sent here never leaves the phone.
 */
interface OnDeviceAssistant {
    suspend fun status(): OnDeviceStatus

    /** Downloads the on-device model. Returns true when it is ready to use. */
    suspend fun download(): Boolean

    /** Sends the history to the on-device model and returns the reply text. */
    suspend fun reply(messages: List<AssistantMessageDto>): String
}

/**
 * ML Kit GenAI Prompt API implementation. The model is provided by Android's
 * AICore (Gemini Nano). On phones without AICore the status is UNAVAILABLE.
 */
class MlKitOnDeviceAssistant : OnDeviceAssistant {
    private val model: GenerativeModel by lazy { Generation.getClient() }

    override suspend fun status(): OnDeviceStatus = try {
        when (model.checkStatus()) {
            FeatureStatus.AVAILABLE -> OnDeviceStatus.AVAILABLE
            FeatureStatus.DOWNLOADABLE -> OnDeviceStatus.DOWNLOADABLE
            FeatureStatus.DOWNLOADING -> OnDeviceStatus.DOWNLOADING
            else -> OnDeviceStatus.UNAVAILABLE
        }
    } catch (_: Exception) {
        // No AICore or a missing model configuration: the model is not usable.
        OnDeviceStatus.UNAVAILABLE
    }

    override suspend fun download(): Boolean {
        var done = false
        try {
            model.download().collect { update ->
                when (update) {
                    is DownloadStatus.DownloadCompleted -> done = true
                    is DownloadStatus.DownloadFailed -> done = false
                    else -> Unit
                }
            }
        } catch (_: Exception) {
            return false
        }
        return done
    }

    override suspend fun reply(messages: List<AssistantMessageDto>): String {
        val response = model.generateContent(buildOnDevicePrompt(messages))
        return response.candidates.firstOrNull()?.text?.trim().orEmpty()
    }
}

internal const val ON_DEVICE_SYSTEM_PROMPT =
    "You are the NEMOTEX assistant. Answer briefly and clearly. " +
        "Do not claim to read the user's chats."

/** Builds one plain-text prompt from the chat history for the on-device model. */
internal fun buildOnDevicePrompt(messages: List<AssistantMessageDto>): String {
    val builder = StringBuilder(ON_DEVICE_SYSTEM_PROMPT).append("\n\n")
    for (message in messages.takeLast(MAX_ON_DEVICE_MESSAGES)) {
        val speaker = if (message.role == "assistant") "Assistant" else "User"
        builder.append(speaker).append(": ").append(message.content).append('\n')
    }
    builder.append("Assistant:")
    return builder.toString()
}

private const val MAX_ON_DEVICE_MESSAGES = 20
