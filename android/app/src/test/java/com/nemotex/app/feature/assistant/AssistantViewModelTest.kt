package com.nemotex.app.feature.assistant

import com.nemotex.app.R
import com.nemotex.app.data.assistant.AssistantRepository
import com.nemotex.app.data.assistant.OnDeviceAssistant
import com.nemotex.app.data.assistant.OnDeviceStatus
import com.nemotex.app.data.assistant.buildOnDevicePrompt
import com.nemotex.app.data.auth.AuthState
import com.nemotex.app.data.auth.SessionProvider
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.AssistantApi
import com.nemotex.app.data.remote.AssistantChatRequest
import com.nemotex.app.data.remote.AssistantConfigDto
import com.nemotex.app.data.remote.AssistantMessageDto
import com.nemotex.app.data.remote.AssistantReplyDto
import com.nemotex.app.data.remote.SmartRepliesDto
import com.nemotex.app.data.remote.SmartRepliesRequest
import com.nemotex.app.data.remote.TranslateRequest
import com.nemotex.app.data.remote.TranslationDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

private class FakeAssistantApi : AssistantApi {
    var enabled = true
    var reply = "  cloud answer  "
    var configError: Exception? = null
    val chatRequests = mutableListOf<AssistantChatRequest>()

    override suspend fun config(accessToken: String): AssistantConfigDto {
        configError?.let { throw it }
        return AssistantConfigDto(enabled = enabled)
    }

    override suspend fun chat(
        accessToken: String,
        request: AssistantChatRequest,
    ): AssistantReplyDto {
        chatRequests += request
        return AssistantReplyDto(reply = reply)
    }

    override suspend fun smartReplies(
        accessToken: String,
        request: SmartRepliesRequest,
    ): SmartRepliesDto = SmartRepliesDto()

    override suspend fun translate(
        accessToken: String,
        request: TranslateRequest,
    ): TranslationDto = TranslationDto("")
}

private class FakeSession : SessionProvider {
    override val state: StateFlow<AuthState> = MutableStateFlow(AuthState.SignedOut)
    override suspend fun <T> withToken(block: suspend (String) -> T): T = block("access-token")
    override suspend fun freshToken(): String = "access-token"
    override fun currentUserId(): String? = null
}

private class FakeOnDevice(
    var currentStatus: OnDeviceStatus = OnDeviceStatus.UNAVAILABLE,
    var downloadResult: Boolean = true,
    var replyText: String = "  local answer  ",
) : OnDeviceAssistant {
    val prompts = mutableListOf<List<AssistantMessageDto>>()
    var downloads = 0

    override suspend fun status(): OnDeviceStatus = currentStatus

    override suspend fun download(): Boolean {
        downloads++
        if (downloadResult) currentStatus = OnDeviceStatus.AVAILABLE
        return downloadResult
    }

    override suspend fun reply(messages: List<AssistantMessageDto>): String {
        prompts += messages
        return replyText
    }
}

class AssistantViewModelTest {
    private val api = FakeAssistantApi()
    private val onDevice = FakeOnDevice()
    private val repository = AssistantRepository(api, FakeSession())

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun prefersTheServerWhenItIsEnabled() = runTest {
        onDevice.currentStatus = OnDeviceStatus.AVAILABLE
        val viewModel = AssistantViewModel(repository, onDevice)

        val state = viewModel.uiState.value
        assertFalse(state.checking)
        assertEquals(AssistantMode.SERVER, state.mode)
        assertTrue(state.serverReady)
        assertTrue(state.deviceReady)
        assertTrue(state.canChat)

        viewModel.onInputChange("Hello")
        viewModel.send()

        val sent = viewModel.uiState.value
        assertEquals("cloud answer", sent.messages.last().content)
        assertEquals(1, api.chatRequests.size)
        assertTrue(onDevice.prompts.isEmpty())
        assertNull(sent.errorRes)
    }

    @Test
    fun usesTheOnDeviceModelWhenTheServerAssistantIsOff() = runTest {
        api.enabled = false
        onDevice.currentStatus = OnDeviceStatus.AVAILABLE
        val viewModel = AssistantViewModel(repository, onDevice)

        val state = viewModel.uiState.value
        assertEquals(AssistantMode.DEVICE, state.mode)
        assertTrue(state.canChat)
        assertTrue(state.available)

        viewModel.onInputChange("Hi there")
        viewModel.send()

        val sent = viewModel.uiState.value
        assertEquals("local answer", sent.messages.last().content)
        assertEquals(1, onDevice.prompts.size)
        assertEquals("Hi there", onDevice.prompts.single().last().content)
        assertEquals(0, api.chatRequests.size)
        assertNull(sent.errorRes)
    }

    @Test
    fun usesTheOnDeviceModelWhenTheServerCannotBeReached() = runTest {
        api.configError = IOException("offline")
        onDevice.currentStatus = OnDeviceStatus.AVAILABLE
        val viewModel = AssistantViewModel(repository, onDevice)

        val state = viewModel.uiState.value
        assertEquals(AssistantMode.DEVICE, state.mode)
        assertNull(state.serverEnabled)
        assertTrue(state.available)
        assertNull(state.errorRes)
    }

    @Test
    fun downloadsTheOnDeviceModelThenSelectsIt() = runTest {
        api.enabled = false
        onDevice.currentStatus = OnDeviceStatus.DOWNLOADABLE
        val viewModel = AssistantViewModel(repository, onDevice)

        val before = viewModel.uiState.value
        assertTrue(before.deviceNeedsDownload)
        assertFalse(before.available)
        assertFalse(before.canChat)

        viewModel.downloadModel()

        val after = viewModel.uiState.value
        assertEquals(1, onDevice.downloads)
        assertFalse(after.downloading)
        assertEquals(OnDeviceStatus.AVAILABLE, after.deviceStatus)
        assertEquals(AssistantMode.DEVICE, after.mode)
        assertTrue(after.canChat)
        assertNull(after.errorRes)
    }

    @Test
    fun reportsTheDisabledStateWhenNeitherSourceIsAvailable() = runTest {
        api.enabled = false
        onDevice.currentStatus = OnDeviceStatus.UNAVAILABLE
        val viewModel = AssistantViewModel(repository, onDevice)

        val state = viewModel.uiState.value
        assertFalse(state.available)
        assertFalse(state.deviceNeedsDownload)
        assertFalse(state.canChat)
        assertNull(state.errorRes)

        // Sending is ignored when no source can answer.
        viewModel.onInputChange("Hello")
        viewModel.send()
        assertTrue(viewModel.uiState.value.messages.isEmpty())
    }

    @Test
    fun aFailedDownloadShowsTheDownloadError() = runTest {
        api.enabled = false
        onDevice.currentStatus = OnDeviceStatus.DOWNLOADABLE
        onDevice.downloadResult = false
        val viewModel = AssistantViewModel(repository, onDevice)

        viewModel.downloadModel()

        val state = viewModel.uiState.value
        assertEquals(R.string.error_on_device_download, state.errorRes)
        assertFalse(state.canChat)
    }

    @Test
    fun serverFailureIsMappedToTheAssistantError() = runTest {
        api.reply = ""
        val viewModel = AssistantViewModel(repository, onDevice)
        viewModel.onInputChange("Hello")
        viewModel.send()
        assertEquals(R.string.error_assistant_failed, viewModel.uiState.value.errorRes)

        api.configError = ApiException(503, "off")
        val disabled = AssistantViewModel(repository, onDevice)
        assertEquals(AssistantMode.SERVER, disabled.uiState.value.mode)
        assertFalse(disabled.uiState.value.available)
    }

    @Test
    fun onDevicePromptUsesOnlyTheRecentHistory() {
        val history = (1..25).map { index ->
            AssistantMessageDto(if (index % 2 == 0) "assistant" else "user", "message $index")
        }

        val prompt = buildOnDevicePrompt(history)

        assertTrue(prompt.contains("NEMOTEX assistant"))
        assertTrue(prompt.contains("Assistant: message 6"))
        assertTrue(prompt.contains("User: message 7"))
        assertTrue(prompt.contains("User: message 25"))
        assertFalse(prompt.contains("message 5\n"))
        assertTrue(prompt.endsWith("Assistant:"))
    }
}
