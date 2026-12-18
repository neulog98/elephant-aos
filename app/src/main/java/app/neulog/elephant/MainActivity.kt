package app.neulog.elephant

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant

private val Teal = Color(0xFF0B675F)
private val Ink = Color(0xFF18201F)
private val Muted = Color(0xFF4F5C59)
private val Line = Color(0xFFE5E9E8)
private val Pale = Color(0xFFEAF5F3)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = getSharedPreferences("area_only", MODE_PRIVATE)
        setContent {
            val model: ScreenModel = viewModel()
            LaunchedEffect(Unit) { model.initialize(Area.fromCode(prefs.getString("area", null))) }
            val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (granted) model.locate { suggestArea(applicationContext) } else model.locationUnavailable()
            }
            val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                if (uri != null) model.selectPhoto { importPhoto(contentResolver, uri) }
            }
            MaterialTheme(colorScheme = lightColorScheme(
                primary = Teal, secondary = Teal, surface = Color.White, background = Color.White,
                onSurface = Ink, onBackground = Ink, outlineVariant = Line,
            )) {
                App(model, confirmArea = {
                    prefs.edit().putString("area", it.code).apply()
                    model.applyArea(it)
                }, requestLocation = {
                    if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED)
                        model.locate { suggestArea(applicationContext) }
                    else location.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                }, pickPhoto = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(model: ScreenModel, confirmArea: (Area) -> Unit, requestLocation: () -> Unit, pickPhoto: () -> Unit) {
    var connection by rememberSaveable { mutableStateOf(false) }
    BackHandler(model.screen == Screen.COMPOSE || (model.screen == Screen.AREA && model.area != null)) {
        if (model.screen == Screen.COMPOSE) model.closeComposer() else model.closeArea()
    }
    Scaffold(
        containerColor = Color.White,
        topBar = {
            when (model.screen) {
                Screen.FEED -> TopAppBar(
                    title = { TextButton(onClick = model::chooseArea) { Text((model.area?.displayName ?: "동네 선택") + "  ▾",
                        style = MaterialTheme.typography.titleLarge, color = Ink, fontWeight = FontWeight.Bold) } },
                    actions = { TextButton(onClick = { connection = true }) { Text(if (model.online) "서버 연결됨" else "데모") } },
                )
                Screen.AREA -> CenterAlignedTopAppBar(
                    title = { Text("동네 선택") },
                    navigationIcon = { if (model.area != null) TextButton(onClick = model::closeArea) { Text("닫기") } },
                )
                Screen.COMPOSE -> CenterAlignedTopAppBar(
                    title = { Text("글쓰기") },
                    navigationIcon = { TextButton(onClick = model::closeComposer,
                        enabled = model.sendState != SendState.SENDING && !model.importing) { Text("닫기") } },
                    actions = { TextButton(onClick = model::publish,
                        enabled = PostBody.valid(model.body) && model.sendState != SendState.SENDING &&
                            model.sendState != SendState.UNKNOWN && !model.importing) {
                        Text(when (model.sendState) {
                            SendState.SENDING -> "올리는 중"
                            SendState.FAILED -> "다시 올리기"
                            else -> "올리기"
                        }, fontWeight = FontWeight.Bold)
                    } },
                )
            }
        },
    ) { inset ->
        Surface(Modifier.fillMaxSize().padding(inset).imePadding()) {
            when (model.screen) {
                Screen.FEED -> Feed(model)
                Screen.AREA -> AreaSelection(model, confirmArea, requestLocation)
                Screen.COMPOSE -> Composer(model, pickPhoto)
            }
        }
    }
    if (connection) Connection(model, dismiss = { connection = false })
}

@Composable
private fun Feed(model: ScreenModel) {
    Column(Modifier.fillMaxSize()) {
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("최신 글", color = Muted, fontWeight = FontWeight.Bold)
            TextButton(onClick = model::refresh, enabled = !model.loading) { Text("새로고침") }
        }
        if (model.sendState == SendState.UNKNOWN) {
            Text("게시 여부를 확인해 주세요. 같은 글이 없을 때만 다시 올려주세요.",
                Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = Muted)
        }
        when {
            model.loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(28.dp))
            }
            model.feedError -> Column(Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("글을 불러오지 못했어요", fontWeight = FontWeight.Bold)
                TextButton(onClick = model::refresh) { Text("다시 시도") }
            }
            model.rows.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("아직 올라온 글이 없어요", fontWeight = FontWeight.Bold)
            }
            else -> LazyColumn(Modifier.weight(1f)) {
                items(model.rows, key = { it.id }) { post ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(post.authorName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                            Text(relativeTime(post.createdAt), color = Muted, style = MaterialTheme.typography.labelMedium)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(post.body, style = MaterialTheme.typography.bodyLarge)
                        if (post.imagePath != null) {
                            val bitmap by produceState<Bitmap?>(null, post.id, post.imagePath, model.sourceGeneration) {
                                value = null
                                value = try {
                                    model.photo(post)?.let { decodePreview(it) }
                                } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                            }
                            bitmap?.let {
                                Spacer(Modifier.height(10.dp))
                                Image(it.asImageBitmap(), "첨부 사진", Modifier.fillMaxWidth().heightIn(max = 220.dp),
                                    contentScale = ContentScale.Fit)
                            }
                        }
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 20.dp))
                }
            }
        }
        HorizontalDivider()
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), contentAlignment = Alignment.CenterEnd) {
            Button(onClick = model::compose) { Text(if (model.sendState == SendState.UNKNOWN) "작성 중인 글" else "글쓰기") }
        }
    }
}

@Composable
private fun AreaSelection(model: ScreenModel, confirm: (Area) -> Unit, request: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        HorizontalDivider()
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp)) {
            TextButton(onClick = request, enabled = !model.locating) {
                Text(if (model.locating) "현재 위치 확인 중" else "현재 위치로 찾기", fontWeight = FontWeight.Bold)
            }
            Text("동네를 추천할 때만 위치를 사용해요.", color = Muted)
            model.locationNote?.let { Text(it, Modifier.fillMaxWidth().padding(top = 12.dp).background(Pale).padding(12.dp)) }
            Text("직접 선택", Modifier.padding(top = 24.dp, bottom = 10.dp), color = Muted)
            Area.entries.forEach { area ->
                Row(Modifier.fillMaxWidth().selectable(selected = model.choice == area, role = Role.RadioButton,
                    onClick = { model.changeChoice(area) }).padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(area.displayName, fontWeight = FontWeight.Bold)
                        Text(area.detail, color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    RadioButton(selected = model.choice == area, onClick = null)
                }
                HorizontalDivider()
            }
        }
        Button(onClick = { confirm(model.choice) }, modifier = Modifier.fillMaxWidth().padding(20.dp)) { Text("이 동네 보기") }
    }
}

@Composable
private fun Composer(model: ScreenModel, pick: () -> Unit) {
    val sending = model.sendState == SendState.SENDING
    val editAllowed = !sending && !model.importing
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        HorizontalDivider()
        Text("게시할 동네   " + (model.area?.displayName ?: ""), Modifier.padding(vertical = 16.dp), color = Muted)
        OutlinedTextField(value = model.body, onValueChange = model::editBody,
            label = { Text("본문") }, placeholder = { Text("이웃에게 나누고 싶은 이야기를 적어주세요.") },
            minLines = 4, modifier = Modifier.fillMaxWidth(), enabled = !sending)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("앞뒤 공백 제외 · 10~140자", color = Muted, style = MaterialTheme.typography.bodySmall)
            Text(PostBody.count(model.body).toString() + " / 140", color = Muted, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(16.dp))
        val photo = model.attachment
        if (photo == null) {
            TextButton(onClick = pick, enabled = editAllowed) { Text(if (model.importing) "사진 불러오는 중" else "사진 추가 · 선택") }
        } else {
            val preview by produceState<Bitmap?>(null, photo) { value = decodePreview(photo) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                preview?.let { Image(it.asImageBitmap(), "첨부 사진 미리보기", Modifier.size(90.dp), contentScale = ContentScale.Crop) }
                TextButton(onClick = pick, enabled = editAllowed) { Text("교체") }
                TextButton(onClick = model::removePhoto, enabled = editAllowed) { Text("삭제") }
            }
            if (model.importing) Text("사진 불러오는 중")
        }
        if (model.photoError) Text("사진을 열지 못했어요. 다른 사진을 선택해 주세요.", color = MaterialTheme.colorScheme.error)
        if (sending) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
        if (model.sendState == SendState.FAILED) {
            val error = when (model.sendStatus) {
                401 -> "서버 연결 설정에서 데모 인증을 확인해 주세요."
                413, 415 -> "첨부 사진을 바꾸거나 빼고 올려주세요."
                429 -> "요청이 많아요. 잠시 뒤 다시 시도해 주세요."
                else -> "글을 올리지 못했어요. 작성 내용은 남아 있어요."
            }
            Text(error, Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error)
        }
        if (model.sendState == SendState.UNKNOWN) {
            Text("서버의 답을 받지 못했어요. 먼저 피드에서 게시 여부를 확인해 주세요.",
                Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = model::inspectFeed) { Text("피드 확인") }
            TextButton(onClick = model::acknowledgeUncertain) { Text("게시되지 않은 것 확인") }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Connection(model: ScreenModel, dismiss: () -> Unit) {
    var origin by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") } // Never use SavedState, preferences or logs for credentials.
    var invalid by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("데모 서버 연결") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("로컬 데모는 서버 없이 동작해요. 연결 정보는 앱 프로세스가 종료되면 지워져요.")
                OutlinedTextField(origin, { origin = it }, label = { Text("HTTPS 서버 주소") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(token, { token = it }, label = { Text("데모 토큰") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                if (invalid) Text("HTTPS 서버 주소와 데모 토큰을 확인해 주세요.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = { if (model.connect(origin, token)) dismiss() else invalid = true }) { Text("연결") } },
        dismissButton = { TextButton(onClick = { model.disconnect(); dismiss() }) { Text("로컬 데모") } })
}

private suspend fun decodePreview(bytes: ByteArray): Bitmap? = withContext(Dispatchers.Default) {
    if (bytes.size !in 1..MAX_PHOTO_BYTES) return@withContext null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth !in 1..1600 || bounds.outHeight !in 1..1600 || bounds.outMimeType != "image/jpeg") return@withContext null
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 2 })
}

private fun relativeTime(instant: Instant): String {
    val minutes = Duration.between(instant, Instant.now()).toMinutes().coerceAtLeast(0)
    return when { minutes < 1 -> "방금"; minutes < 60 -> minutes.toString() + "분 전"
        minutes < 1440 -> (minutes / 60).toString() + "시간 전"; else -> (minutes / 1440).toString() + "일 전" }
}
