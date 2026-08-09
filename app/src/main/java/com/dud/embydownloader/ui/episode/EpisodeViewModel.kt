package com.dud.embydownloader.ui.episode

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.dud.embydownloader.EmbyDownloaderApp
import com.dud.embydownloader.data.AppSession
import com.dud.embydownloader.data.SettingsRepository
import com.dud.embydownloader.download.TransferRepository
import com.dud.embydownloader.emby.model.BaseItemDto
import com.dud.embydownloader.emby.model.MediaStreamInfo
import com.dud.embydownloader.emby.model.SeasonOption
import com.dud.embydownloader.emby.model.StreamTrackSelection
import com.dud.embydownloader.emby.model.isMkvContainer
import com.dud.embydownloader.emby.model.primaryMediaSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class EpisodeUiState(
    val parent: BaseItemDto,
    val items: List<BaseItemDto> = emptyList(),
    val seasons: List<SeasonOption> = listOf(SeasonOption.all()),
    val selectedSeason: SeasonOption = SeasonOption.all(),
    val selectedIds: Set<String> = emptySet(),
    val loading: Boolean = false,
    val error: String? = null,
    val enqueueMessage: String? = null,
    val showSeasonFilter: Boolean = false,
    val trackPicker: TrackPickerState? = null
)

class EpisodeViewModel(
    parent: BaseItemDto,
    private val transferRepository: TransferRepository = EmbyDownloaderApp.transferRepository,
    private val settingsRepository: SettingsRepository = EmbyDownloaderApp.settingsRepository
) : ViewModel() {
    private val _uiState = MutableStateFlow(EpisodeUiState(parent = parent))
    val uiState: StateFlow<EpisodeUiState> = _uiState.asStateFlow()

    private var pendingMkvItems: List<BaseItemDto> = emptyList()
    private var pendingNonMkvItems: List<BaseItemDto> = emptyList()
    private var pendingSelections: MutableMap<String, StreamTrackSelection> = mutableMapOf()
    private var referenceAudioLang: String? = null
    private var referenceSubLang: String? = null

    init {
        load()
    }

    fun load() {
        val parent = _uiState.value.parent
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            try {
                withContext(Dispatchers.IO) {
                    val client = AppSession.createClient()
                    if (parent.Type == "Series" && !parent.Id.isNullOrBlank()) {
                        val seasons = client.getSeasons(parent.Id)
                        val options = listOf(SeasonOption.all()) + seasons.map { SeasonOption.from(it) }
                        val episodes = client.getEpisodes(parent.Id)
                        _uiState.update {
                            it.copy(
                                loading = false,
                                seasons = options,
                                items = episodes,
                                showSeasonFilter = seasons.isNotEmpty(),
                                selectedIds = emptySet()
                            )
                        }
                    } else {
                        val items = client.getDownloadableItems(parent)
                        _uiState.update {
                            it.copy(
                                loading = false,
                                items = items,
                                showSeasonFilter = false,
                                selectedIds = emptySet()
                            )
                        }
                    }
                }
            } catch (ex: Exception) {
                _uiState.update {
                    it.copy(loading = false, error = ex.message ?: "加载失败")
                }
            }
        }
    }

    fun selectSeason(option: SeasonOption) {
        val parent = _uiState.value.parent
        val seriesId = parent.Id ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(selectedSeason = option, loading = true, error = null) }
            try {
                val episodes = withContext(Dispatchers.IO) {
                    AppSession.createClient().getEpisodes(seriesId, option.season?.Id)
                }
                _uiState.update {
                    it.copy(loading = false, items = episodes, selectedIds = emptySet())
                }
            } catch (ex: Exception) {
                _uiState.update {
                    it.copy(loading = false, error = ex.message ?: "加载失败")
                }
            }
        }
    }

    fun toggle(itemId: String) {
        _uiState.update { state ->
            val next = state.selectedIds.toMutableSet()
            if (!next.add(itemId)) next.remove(itemId)
            state.copy(selectedIds = next)
        }
    }

    fun selectAll(selected: Boolean) {
        _uiState.update { state ->
            state.copy(
                selectedIds = if (selected) {
                    state.items.mapNotNull { it.Id }.toSet()
                } else {
                    emptySet()
                }
            )
        }
    }

    fun enqueueSelected() {
        val state = _uiState.value
        val selected = state.items.filter { it.Id != null && it.Id in state.selectedIds }
        if (selected.isEmpty()) {
            _uiState.update { it.copy(enqueueMessage = "请先选择要下载的项目") }
            return
        }

        viewModelScope.launch {
            val trackSelectEnabled = settingsRepository.trackSelectDownloadEnabled.first()
            if (!trackSelectEnabled) {
                finishEnqueue(selected, emptyMap())
                return@launch
            }
            val resolvedMkv = withContext(Dispatchers.IO) {
                resolveMkvItems(selected)
            }
            val rest = selected.filter { item -> resolvedMkv.none { it.Id == item.Id } }
            if (resolvedMkv.isEmpty()) {
                finishEnqueue(selected, emptyMap())
                return@launch
            }
            pendingMkvItems = resolvedMkv
            pendingNonMkvItems = rest
            pendingSelections = mutableMapOf()
            referenceAudioLang = null
            referenceSubLang = null
            openTrackPickerFor(resolvedMkv.first(), remaining = resolvedMkv.size - 1)
        }
    }

    fun dismissTrackPicker() {
        pendingMkvItems = emptyList()
        pendingNonMkvItems = emptyList()
        pendingSelections.clear()
        _uiState.update { it.copy(trackPicker = null) }
    }

    fun confirmTrackSelection(selection: StreamTrackSelection, applyToRemaining: Boolean) {
        viewModelScope.launch {
            val format = settingsRepository.currentRemuxOutputFormat().container
            val normalized = selection.copy(outputContainer = format)
            confirmTrackSelectionInternal(normalized, applyToRemaining)
        }
    }

    private fun confirmTrackSelectionInternal(selection: StreamTrackSelection, applyToRemaining: Boolean) {
        val current = pendingMkvItems.firstOrNull() ?: return
        val currentId = current.Id ?: return
        pendingSelections[currentId] = selection

        val template = _uiState.value.trackPicker
        val chosenAudio = template?.audioTracks?.firstOrNull { it.Index == selection.audioStreamIndex }
        val chosenSub = template?.subtitleTracks?.firstOrNull { it.Index == selection.subtitleStreamIndex }
        referenceAudioLang = chosenAudio?.Language
        referenceSubLang = chosenSub?.Language

        val remaining = pendingMkvItems.drop(1)
        if (remaining.isEmpty()) {
            finishEnqueue(pendingNonMkvItems + pendingMkvItems, pendingSelections.toMap())
            dismissTrackPicker()
            return
        }

        if (applyToRemaining) {
            viewModelScope.launch {
                _uiState.update {
                    it.copy(
                        trackPicker = it.trackPicker?.copy(
                            loading = true,
                            error = null,
                            itemTitle = "正在应用到其余项目…"
                        )
                    )
                }
                withContext(Dispatchers.IO) {
                    for (item in remaining) {
                        val id = item.Id ?: continue
                        val matched = matchSelectionForItem(item, selection)
                        if (matched != null) {
                            pendingSelections[id] = matched
                        } else {
                            // 匹配失败则用该条目默认轨
                            runCatching {
                                val picker = buildPickerState(item, 0)
                                val v = picker.videoTracks.firstOrNull()?.Index ?: return@runCatching
                                val a = picker.audioTracks.firstOrNull { it.IsDefault == true }?.Index
                                    ?: picker.audioTracks.firstOrNull()?.Index
                                    ?: return@runCatching
                                pendingSelections[id] = StreamTrackSelection(
                                    mediaSourceId = picker.mediaSourceId,
                                    playSessionId = picker.playSessionId,
                                    videoStreamIndex = v,
                                    audioStreamIndex = a,
                                    subtitleStreamIndex = pickByPreference(
                                        picker.subtitleTracks,
                                        preferredIndex = selection.subtitleStreamIndex,
                                        preferredLang = referenceSubLang
                                    )?.Index,
                                    outputContainer = selection.outputContainer
                                )
                            }
                        }
                    }
                }
                finishEnqueue(pendingNonMkvItems + pendingMkvItems, pendingSelections.toMap())
                dismissTrackPicker()
            }
            return
        }

        pendingMkvItems = remaining
        openTrackPickerFor(remaining.first(), remaining = remaining.size - 1)
    }

    fun consumeMessage() {
        _uiState.update { it.copy(enqueueMessage = null) }
    }

    private fun finishEnqueue(
        items: List<BaseItemDto>,
        selections: Map<String, StreamTrackSelection>
    ) {
        val ok = transferRepository.enqueue(items, selections)
        _uiState.update {
            it.copy(
                enqueueMessage = if (ok) "已加入传输队列（${items.size} 项）" else "加入队列失败",
                selectedIds = emptySet(),
                trackPicker = null
            )
        }
        pendingMkvItems = emptyList()
        pendingNonMkvItems = emptyList()
        pendingSelections.clear()
    }

    private fun openTrackPickerFor(item: BaseItemDto, remaining: Int) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    trackPicker = TrackPickerState(
                        itemTitle = item.displayTitle(),
                        mediaSourceId = "",
                        playSessionId = null,
                        videoTracks = emptyList(),
                        audioTracks = emptyList(),
                        subtitleTracks = emptyList(),
                        remainingCount = remaining,
                        loading = true
                    )
                )
            }
            try {
                val picker = withContext(Dispatchers.IO) { buildPickerState(item, remaining) }
                _uiState.update { it.copy(trackPicker = picker) }
            } catch (ex: Exception) {
                _uiState.update {
                    it.copy(
                        trackPicker = TrackPickerState(
                            itemTitle = item.displayTitle(),
                            mediaSourceId = "",
                            playSessionId = null,
                            videoTracks = emptyList(),
                            audioTracks = emptyList(),
                            subtitleTracks = emptyList(),
                            remainingCount = remaining,
                            loading = false,
                            error = ex.message ?: "解析轨道失败"
                        )
                    )
                }
            }
        }
    }

    private fun resolveMkvItems(selected: List<BaseItemDto>): List<BaseItemDto> {
        val client = AppSession.createClient()
        val result = mutableListOf<BaseItemDto>()
        for (item in selected) {
            if (item.Type == "Audio" || item.Type == "MusicAlbum") continue
            if (!looksLikeVideo(item) && !item.isMkvContainer()) continue
            val resolved = runCatching { client.resolveItemForTracks(item) }.getOrDefault(item)
            val container = resolved.Container
                ?: resolved.primaryMediaSource()?.Container
                ?: resolved.Path?.substringAfterLast('.', "")
            val isMkv = container.equals("mkv", true) || container.equals("matroska", true)
            if (isMkv) result += resolved
        }
        return result
    }

    private suspend fun buildPickerState(item: BaseItemDto, remaining: Int): TrackPickerState {
        val client = AppSession.createClient()
        val itemId = item.Id ?: throw IllegalStateException("缺少 ID")
        val playback = client.getPlaybackInfo(itemId)
        val source = playback.MediaSources?.firstOrNull { !it.Id.isNullOrBlank() }
            ?: playback.MediaSources?.firstOrNull()
            ?: item.primaryMediaSource()
            ?: throw IllegalStateException("没有可用的媒体源")
        val streams = source.MediaStreams.orEmpty()
        val video = streams.filter { it.Type.equals("Video", true) && it.Index != null }
        val audio = streams.filter { it.Type.equals("Audio", true) && it.Index != null }
        val subtitle = streams.filter {
            it.Type.equals("Subtitle", true) &&
                it.Index != null &&
                it.IsExternal != true // 外挂字幕不在容器内，无法从本文件混入
        }
        if (video.isEmpty() || audio.isEmpty()) {
            throw IllegalStateException("未找到可用的视频轨或音频轨")
        }
        val format = settingsRepository.currentRemuxOutputFormat()
        return TrackPickerState(
            itemTitle = item.displayTitle(),
            mediaSourceId = source.Id ?: throw IllegalStateException("媒体源缺少 ID"),
            playSessionId = playback.PlaySessionId,
            videoTracks = video,
            audioTracks = audio,
            subtitleTracks = subtitle,
            outputContainer = format.container,
            remainingCount = remaining,
            loading = false
        )
    }

    private fun matchSelectionForItem(
        item: BaseItemDto,
        template: StreamTrackSelection
    ): StreamTrackSelection? {
        val client = AppSession.createClient()
        val itemId = item.Id ?: return null
        val playback = runCatching { client.getPlaybackInfo(itemId) }.getOrNull() ?: return null
        val source = playback.MediaSources?.firstOrNull { !it.Id.isNullOrBlank() }
            ?: playback.MediaSources?.firstOrNull()
            ?: return null
        val sourceId = source.Id ?: return null
        val streams = source.MediaStreams.orEmpty()

        val video = pickByPreference(
            streams.filter { it.Type.equals("Video", true) },
            preferredIndex = template.videoStreamIndex,
            preferredLang = null
        )?.Index ?: return null

        val audio = pickByPreference(
            streams.filter { it.Type.equals("Audio", true) },
            preferredIndex = template.audioStreamIndex,
            preferredLang = referenceAudioLang
        )?.Index ?: return null

        val subtitle = if (template.subtitleStreamIndex == null) {
            null
        } else {
            pickByPreference(
                streams.filter { it.Type.equals("Subtitle", true) && it.IsExternal != true },
                preferredIndex = template.subtitleStreamIndex,
                preferredLang = referenceSubLang
            )?.Index
        }

        return StreamTrackSelection(
            mediaSourceId = sourceId,
            playSessionId = playback.PlaySessionId,
            videoStreamIndex = video,
            audioStreamIndex = audio,
            subtitleStreamIndex = subtitle,
            outputContainer = template.outputContainer
        )
    }

    private fun pickByPreference(
        tracks: List<MediaStreamInfo>,
        preferredIndex: Int?,
        preferredLang: String?
    ): MediaStreamInfo? {
        if (tracks.isEmpty()) return null
        preferredLang?.takeIf { it.isNotBlank() }?.let { lang ->
            tracks.firstOrNull { it.Language.equals(lang, true) }?.let { return it }
        }
        preferredIndex?.let { idx ->
            tracks.firstOrNull { it.Index == idx }?.let { return it }
        }
        return tracks.firstOrNull { it.IsDefault == true } ?: tracks.firstOrNull()
    }

    private fun looksLikeVideo(item: BaseItemDto): Boolean =
        item.Type == "Movie" || item.Type == "Episode" || item.Type == "Video"

    companion object {
        fun factory(parent: BaseItemDto): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    EpisodeViewModel(parent) as T
            }
    }
}
