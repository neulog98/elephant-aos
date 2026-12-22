package app.neulog.elephant

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

enum class Screen { FEED, AREA, COMPOSE }
enum class SendState { IDLE, SENDING, FAILED, UNKNOWN }

class ScreenModel : ViewModel() {
    var screen by mutableStateOf(Screen.AREA)
        private set
    var area by mutableStateOf<Area?>(null)
        private set
    var choice by mutableStateOf(Area.SILLIM)
        private set
    var rows by mutableStateOf<List<Post>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var feedError by mutableStateOf(false)
        private set
    var locationNote by mutableStateOf<String?>(null)
        private set
    var locating by mutableStateOf(false)
        private set
    var body by mutableStateOf("")
        private set
    var attachments by mutableStateOf<List<ByteArray>>(emptyList())
        private set
    var importing by mutableStateOf(false)
        private set
    var photoError by mutableStateOf(false)
        private set
    var sendState by mutableStateOf(SendState.IDLE)
        private set
    var sendStatus by mutableStateOf<Int?>(null)
        private set
    var online by mutableStateOf(false)
        private set
    var sourceGeneration by mutableStateOf(0)
        private set

    private val demo = DemoPosts()
    private var source: Posts = demo
    private var feedJob: Job? = null
    private var feedSequence = 0
    private var locationJob: Job? = null

    fun initialize(savedArea: Area?) {
        if (area != null || savedArea == null) return
        applyArea(savedArea)
    }

    fun chooseArea() {
        if (sendState == SendState.SENDING || importing) return
        choice = area ?: Area.SILLIM
        locationNote = null
        screen = Screen.AREA
    }

    fun changeChoice(next: Area) { choice = next; locationNote = null }

    fun applyArea(next: Area) {
        area = next
        choice = next
        leaveLocation()
        screen = Screen.FEED
        refresh()
    }

    fun leaveLocation() {
        locationJob?.cancel()
        locationJob = null
        locating = false
    }

    fun closeArea() {
        if (area != null) {
            leaveLocation()
            screen = Screen.FEED
        }
    }

    fun locationUnavailable() {
        locating = false
        locationNote = "현재 위치를 확인하지 못했어요. 아래에서 직접 선택할 수 있어요."
    }

    fun locate(find: suspend () -> Area?) {
        if (locating || screen != Screen.AREA) return
        locating = true
        locationNote = null
        locationJob = viewModelScope.launch {
            val found = find()
            if (found == null) locationUnavailable() else {
                locating = false
                choice = found
                locationNote = "현재 위치 근처: " + found.displayName + " · 맞는 동네인지 확인해 주세요."
            }
        }
    }

    fun refresh() {
        val current = area ?: return
        val service = source
        val request = ++feedSequence
        feedJob?.cancel()
        rows = emptyList()
        loading = true
        feedError = false
        feedJob = viewModelScope.launch {
            try {
                val latest = service.list(current)
                if (request == feedSequence) rows = latest
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (request == feedSequence) feedError = true
            } finally {
                if (request == feedSequence) loading = false
            }
        }
    }

    fun compose() { if (area != null) screen = Screen.COMPOSE }
    fun closeComposer() { if (sendState != SendState.SENDING && !importing) screen = Screen.FEED }
    fun editBody(value: String) { if (sendState != SendState.SENDING && value.length <= 8192) body = value }
    fun removePhoto(index: Int) {
        if (!importing && sendState != SendState.SENDING && index in attachments.indices) {
            attachments = attachments.filterIndexed { i, _ -> i != index }
            photoError = false
        }
    }

    fun movePhoto(index: Int, offset: Int) {
        val target = index + offset
        if (!importing && sendState != SendState.SENDING &&
            offset in listOf(-1, 1) && index in attachments.indices && target in attachments.indices) {
            attachments = attachments.toMutableList().apply { add(target, removeAt(index)) }
        }
    }

    fun selectPhotos(count: Int, read: suspend (Int) -> ByteArray) {
        if (importing || sendState == SendState.SENDING || screen != Screen.COMPOSE || count == 0) return
        if (count !in 1..(MAX_PHOTOS - attachments.size)) {
            photoError = true
            return
        }
        importing = true
        photoError = false
        viewModelScope.launch {
            try {
                val incoming = List(count) { read(it) }
                attachments = attachments + incoming
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                photoError = true
            } finally {
                importing = false
            }
        }
    }

    fun publish() {
        val current = area ?: return
        if (!PostBody.valid(body) || importing || sendState == SendState.SENDING || sendState == SendState.UNKNOWN) return
        val text = body
        val draftPhotos = attachments
        sendState = SendState.SENDING
        sendStatus = null
        viewModelScope.launch {
            try {
                source.create(current, text, draftPhotos)
                body = ""
                attachments = emptyList()
                photoError = false
                sendState = SendState.IDLE
                screen = Screen.FEED
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: PostsFailure) {
                sendStatus = e.status
                sendState = if (e.ambiguousWrite) SendState.UNKNOWN else SendState.FAILED
            } catch (_: Exception) {
                sendState = SendState.UNKNOWN
            }
        }
    }

    fun inspectFeed() {
        if (sendState == SendState.UNKNOWN) { screen = Screen.FEED; refresh() }
    }

    fun acknowledgeUncertain() {
        if (sendState == SendState.UNKNOWN) sendState = SendState.IDLE
    }

    fun connect(origin: String, token: String): Boolean {
        val remote = HttpsPosts.connect(origin, token) ?: return false
        source = remote
        sourceGeneration++
        online = true
        refresh()
        return true
    }

    fun disconnect() {
        source = demo
        sourceGeneration++
        online = false
        refresh()
    }

    suspend fun photo(post: Post, index: Int): ByteArray? = source.photo(post, index)
}
