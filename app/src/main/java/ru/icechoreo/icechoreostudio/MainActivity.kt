package ru.icechoreo.icechoreostudio

import android.os.Bundle
import android.content.Context
import android.media.MediaPlayer
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import androidx.compose.ui.viewinterop.AndroidView
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

private enum class Tab(val title: String) { EDITOR("Площадка"), STEPS("Шаги"), WORDS("Словарь"), TRAINER("Кабинет"), SETTINGS("Настройки") }
private enum class Skin { DARK, LIGHT, NEON }
private data class Person(val id: Int, val name: String, val x: Float, val y: Float, val color: Long, val direction: String = "Вперёд")
private data class Frame(val title: String, val people: List<Person>, val element: String = "Переход", val durationMs: Int = 2000, val note: String = "")
private data class Term(val name: String, val category: String, val description: String, val detail: String = "", val videoQuery: String = "")

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); setContent { App() } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val audio = remember { AudioController(context) }
    DisposableEffect(audio) { onDispose { audio.release() } }
    var playbackJob by remember { mutableStateOf<Job?>(null) }
    var skin by remember { mutableStateOf(Skin.DARK) }
    var tab by remember { mutableStateOf(Tab.EDITOR) }
    var programName by remember { mutableStateOf("Моя программа") }
    var discipline by remember { mutableStateOf("Одиночное катание") }
    var programType by remember { mutableStateOf("Произвольная программа") }
    var threeD by remember { mutableStateOf(false) }
    var bpm by remember { mutableIntStateOf(120) }
    var playing by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var message by remember { mutableStateOf("") }
    var selected by remember { mutableIntStateOf(1) }
    var nextId by remember { mutableIntStateOf(3) }
    var stepIndex by remember { mutableIntStateOf(0) }
    var addDialog by remember { mutableStateOf(false) }
    var renameDialog by remember { mutableStateOf(false) }
    var personName by remember { mutableStateOf("") }
    var people by remember { mutableStateOf(listOf(
        Person(1, "Фигурист 1", .35f, .48f, 0xFF42A5F5),
        Person(2, "Фигурист 2", .65f, .52f, 0xFFFFB74D)
    )) }
    var frames by remember { mutableStateOf(listOf(Frame("Старт", people))) }
    val p = colors(skin)
    val chosen = people.firstOrNull { it.id == selected }

    fun syncFrame() { if (frames.isNotEmpty()) frames = frames.toMutableList().also { it[stepIndex] = it[stepIndex].copy(people = people) } }
    fun save(silent: Boolean = false) {
        try {
            val root = JSONObject()
                .put("schemaVersion", 2)
                .put("savedAt", System.currentTimeMillis())
                .put("name", programName)
                .put("discipline", discipline)
                .put("type", programType)
                .put("bpm", bpm)
                .put("skin", skin.name)
                .put("threeD", threeD)
            root.put("frames", JSONArray().apply {
                frames.forEach { f ->
                    put(JSONObject().put("title", f.title).put("element", f.element).put("durationMs", f.durationMs).put("note", f.note).put("people", JSONArray().apply {
                        f.people.forEach { person ->
                            put(JSONObject().put("id", person.id).put("name", person.name).put("x", person.x).put("y", person.y)
                                .put("color", person.color).put("direction", person.direction))
                        }
                    }))
                }
            })
            val ok = context.getSharedPreferences("choreo", Context.MODE_PRIVATE).edit().putString("data", root.toString()).commit()
            if (!silent) message = if (ok) "Программа сохранена" else "Не удалось сохранить программу"
        } catch (_: Exception) { if (!silent) message = "Ошибка сохранения" }
    }
    fun load() {
        try {
            val root = JSONObject(context.getSharedPreferences("choreo", Context.MODE_PRIVATE).getString("data", null) ?: error("empty"))
            programName = root.optString("name", "Моя программа")
            discipline = root.optString("discipline", discipline)
            programType = root.optString("type", programType)
            bpm = root.optInt("bpm", bpm).coerceIn(30, 300)
            skin = runCatching { Skin.valueOf(root.optString("skin", "DARK")) }.getOrDefault(Skin.DARK)
            threeD = root.optBoolean("threeD", false)
            val loaded = mutableListOf<Frame>()
            val fs = root.getJSONArray("frames")
            for (i in 0 until fs.length()) {
                val f = fs.getJSONObject(i); val ps = f.getJSONArray("people"); val list = mutableListOf<Person>()
                for (j in 0 until ps.length()) {
                    val s = ps.getJSONObject(j)
                    list.add(Person(s.getInt("id"), s.getString("name"), s.getDouble("x").toFloat(), s.getDouble("y").toFloat(), s.getLong("color"), s.optString("direction", "Вперёд")))
                }
                loaded.add(Frame(f.optString("title", "Шаг " + (i + 1)), list, f.optString("element", "Переход"), f.optInt("durationMs", 2000).coerceIn(250, 30000), f.optString("note", "")))
            }
            if (loaded.isNotEmpty()) { frames = loaded; stepIndex = 0; people = loaded[0].people; selected = people.firstOrNull()?.id ?: -1; nextId = (people.maxOfOrNull { it.id } ?: 0) + 1 }
            message = "Программа загружена"
        } catch (_: Exception) { message = "Сохранённая программа не найдена" }
    }
    LaunchedEffect(Unit) { load() }
    LaunchedEffect(programName, discipline, programType, bpm, skin, threeD, people, frames) {
        delay(700)
        save(silent = true)
    }
    fun addFrame() { syncFrame(); frames = frames + Frame("Шаг " + (frames.size + 1), people.map { it.copy() }, "Переход", 2000, ""); stepIndex = frames.lastIndex; message = "Шаг добавлен" }
    fun openFrame(i: Int) { if (i in frames.indices) { syncFrame(); stepIndex = i; people = frames[i].people.map { it.copy() }; selected = people.firstOrNull()?.id ?: -1 } }
    fun moveFrame(from: Int, to: Int) {
        if (from !in frames.indices || to !in frames.indices || from == to) return
        syncFrame()
        val reordered = frames.toMutableList()
        val item = reordered.removeAt(from)
        reordered.add(to, item)
        frames = reordered
        stepIndex = when (stepIndex) {
            from -> to
            in minOf(from, to)..maxOf(from, to) -> if (from < to) stepIndex - 1 else stepIndex + 1
            else -> stepIndex
        }
        people = frames[stepIndex].people.map { it.copy() }
        selected = people.firstOrNull()?.id ?: -1
        message = "Порядок шагов изменён"
    }
    fun deleteFrame(index: Int) {
        if (index !in frames.indices) return
        if (frames.size <= 1) { message = "В программе должен остаться хотя бы один шаг"; return }
        syncFrame()
        frames = frames.toMutableList().also { it.removeAt(index) }
        stepIndex = when {
            index < stepIndex -> stepIndex - 1
            index == stepIndex -> minOf(index, frames.lastIndex)
            else -> stepIndex
        }
        people = frames[stepIndex].people.map { it.copy() }
        selected = people.firstOrNull()?.id ?: -1
        message = "Шаг удалён"
    }
    fun stopPlayback() {
        playbackJob?.cancel()
        playbackJob = null
        playing = false
        audio.pause()
        message = "Воспроизведение остановлено"
    }
    fun play() {
        if (playing) return
        syncFrame()
        if (frames.size < 2) { message = "Добавь хотя бы два шага"; return }
        if (stepIndex >= frames.lastIndex) {
            stepIndex = 0
            people = frames.first().people.map { it.copy() }
        }
        val sequence = frames.toList()
        playing = true
        audio.playFromStart()
        playbackJob = scope.launch {
            try {
                for (nextIndex in (stepIndex + 1)..sequence.lastIndex) {
                    val targetFrame = sequence[nextIndex]
                    val target = targetFrame.people
                    val start = people.map { it.copy() }
                    if (start.isEmpty() || target.isEmpty()) {
                        message = "В одном из шагов нет фигуристов"
                        break
                    }
                    val common = start.mapNotNull { a -> target.firstOrNull { it.id == a.id }?.let { a to it } }
                    var risk = false
                    for (i in common.indices) for (j in i + 1 until common.size) {
                        val a0 = common[i].first; val a1 = common[i].second
                        val b0 = common[j].first; val b1 = common[j].second
                        val rx = a0.x - b0.x
                        val ry = a0.y - b0.y
                        val vx = (a1.x - a0.x) - (b1.x - b0.x)
                        val vy = (a1.y - a0.y) - (b1.y - b0.y)
                        val speedSquared = vx * vx + vy * vy
                        val t = if (speedSquared > 0.000001f) (-(rx * vx + ry * vy) / speedSquared).coerceIn(0f, 1f) else 0f
                        if (hypot((rx + vx * t).toDouble(), (ry + vy * t).toDouble()) < .10) risk = true
                    }
                    if (risk) message = "Внимание: возможное пересечение траекторий на шаге ${nextIndex + 1}"
                    val animationFrames = (targetFrame.durationMs / 35).coerceIn(12, 240)
                    for (n in 1..animationFrames) {
                        progress = n / animationFrames.toFloat()
                        people = start.map { a ->
                            val b = target.firstOrNull { it.id == a.id } ?: a
                            a.copy(x = a.x + (b.x - a.x) * progress, y = a.y + (b.y - a.y) * progress)
                        } + target.filter { t -> start.none { it.id == t.id } }
                        delay((targetFrame.durationMs / animationFrames).toLong())
                    }
                    people = target.map { it.copy() }
                    stepIndex = nextIndex
                    frames = frames.toMutableList().also { it[nextIndex] = it[nextIndex].copy(people = people) }
                    progress = 0f
                }
                if (stepIndex == sequence.lastIndex) message = "Программа завершена"
            } finally {
                playing = false
                playbackJob = null
                audio.pause()
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            try {
                syncFrame()
                save(silent = true)
                val raw = context.getSharedPreferences("choreo", Context.MODE_PRIVATE).getString("data", null)
                    ?: error("Не удалось подготовить проект к экспорту")
                context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(raw) }
                    ?: error("Не удалось открыть файл")
                message = "Проект экспортирован"
            } catch (e: Exception) { message = "Ошибка экспорта: ${e.message ?: "неизвестная ошибка"}" }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: error("Не удалось прочитать файл")
                JSONObject(raw).getJSONArray("frames")
                context.getSharedPreferences("choreo", Context.MODE_PRIVATE).edit().putString("data", raw).commit()
                load()
            } catch (e: Exception) { message = "Не удалось импортировать проект: ${e.message ?: "неверный файл"}" }
        }
    }
    fun exportProject() { save(); exportLauncher.launch("${programName.replace(Regex("[^A-Za-zА-Яа-я0-9_-]"), "_")}.json") }
    fun importProject() { importLauncher.launch(arrayOf("application/json", "text/*")) }

    MaterialTheme(colorScheme = if (skin == Skin.LIGHT) lightColorScheme(primary = Color(0xFF176B87), background = p.bg, surface = p.panel) else darkColorScheme(primary = p.accent, background = p.bg, surface = p.panel)) {
        Scaffold(
            containerColor = p.bg,
            topBar = {
                TopAppBar(
                    title = { Column { Text("ХОРЕОГРАФИЯ", fontWeight = FontWeight.Black, letterSpacing = 1.3.sp); Text(programName, color = p.muted, fontSize = 11.sp) } },
                    actions = {
                        IconButton(onClick = { save() }) { Icon(Icons.Default.Save, "Сохранить") }
                        IconButton(onClick = { load() }) { Icon(Icons.Default.FolderOpen, "Загрузить") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = p.bg)
                )
            },
            bottomBar = {
                NavigationBar(containerColor = p.panel) {
                    Tab.values().forEach { t ->
                        NavigationBarItem(selected = tab == t, onClick = { tab = t },
                            icon = { Icon(when (t) { Tab.EDITOR -> Icons.Default.GridOn; Tab.STEPS -> Icons.Default.Timeline; Tab.WORDS -> Icons.Default.MenuBook; Tab.TRAINER -> Icons.Default.Groups; Tab.SETTINGS -> Icons.Default.Tune }, t.title) },
                            label = { Text(t.title, fontSize = 10.sp) })
                    }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 15.dp).imePadding()) {
                if (message.isNotBlank()) Row(Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(10.dp)).background(p.panel).clickable { message = "" }.padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Info, null, tint = p.accent, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text(message, color = p.text, fontSize = 12.sp)
                }
                when (tab) {
                    Tab.EDITOR -> Editor(p, people, frames, selected, threeD, playing, stepIndex, frames.size, chosen, bpm, { bpm = it.coerceIn(30, 300) }, audio,
                        { threeD = !threeD }, { selected = it },
                        { id, x, y -> people = people.map { s -> if (s.id == id) s.copy(x = x.coerceIn(.04f, .96f), y = y.coerceIn(.04f, .96f)) else s }; syncFrame() },
                        { addDialog = true }, { people = people.filterNot { it.id == selected }; selected = people.firstOrNull()?.id ?: -1; syncFrame() },
                        { play() }, { stopPlayback() }, { addFrame() }, { renameDialog = true },
                        { id, direction -> people = people.map { if (it.id == id) it.copy(direction = direction) else it }; syncFrame() })
                    Tab.STEPS -> Steps(p, frames, stepIndex, bpm, { openFrame(it) }, { addFrame() }, { i, title, element, duration, note -> if (i in frames.indices) frames = frames.toMutableList().also { it[i] = it[i].copy(title = title, element = element, durationMs = duration.coerceIn(250, 30000), note = note) }; message = "Параметры шага обновлены" }, { from, to -> moveFrame(from, to) }, { deleteFrame(it) })
                    Tab.WORDS -> Glossary(p)
                    Tab.TRAINER -> TrainerCabinet(p)
                    Tab.SETTINGS -> Settings(p, skin, discipline, programType, { skin = it }, { discipline = it }, { programType = it }, { save() }, { load() }, { exportProject() }, { importProject() })
                }
            }
        }
    }
    if (addDialog) AlertDialog(onDismissRequest = { addDialog = false }, title = { Text("Добавить фигуриста") },
        text = { OutlinedTextField(personName, { personName = it }, label = { Text("Имя или номер") }, singleLine = true) },
        confirmButton = { TextButton(onClick = {
            val palette = listOf(0xFF42A5F5, 0xFFFFB74D, 0xFFAB86F5, 0xFF66CDAA, 0xFFFF7B91)
            val n = personName.ifBlank { "Фигурист $nextId" }
            people = people + Person(nextId, n, .5f, .5f, palette[(nextId - 1) % palette.size])
            selected = nextId++; personName = ""; addDialog = false; syncFrame()
        }) { Text("Добавить") } },
        dismissButton = { TextButton(onClick = { addDialog = false }) { Text("Отмена") } })
    if (renameDialog) AlertDialog(onDismissRequest = { renameDialog = false }, title = { Text("Название программы") },
        text = { OutlinedTextField(programName, { programName = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { renameDialog = false }) { Text("Готово") } })
}

private data class Palette(val bg: Color, val panel: Color, val text: Color, val muted: Color, val accent: Color, val ice: Color)
@Composable private fun colors(s: Skin) = when (s) {
    Skin.LIGHT -> Palette(Color(0xFFF1F6F8), Color.White, Color(0xFF17232D), Color(0xFF647784), Color(0xFF176B87), Color(0xFFE6F4FA))
    Skin.NEON -> Palette(Color(0xFF080D14), Color(0xFF101B24), Color(0xFFE5FFF9), Color(0xFF8DAAA8), Color(0xFF63F5D1), Color(0xFF122B32))
    Skin.DARK -> Palette(Color(0xFF0B1118), Color(0xFF151F2B), Color(0xFFEAF1F7), Color(0xFF91A2B2), Color(0xFF76C7F0), Color(0xFF172C3A))
}

@Composable
private fun Editor(
    c: Palette, people: List<Person>, frames: List<Frame>, selected: Int, threeD: Boolean, playing: Boolean, step: Int, count: Int, chosen: Person?, bpm: Int, setBpm: (Int) -> Unit, audio: AudioController,
    toggle3d: () -> Unit, select: (Int) -> Unit, move: (Int, Float, Float) -> Unit,
    add: () -> Unit, remove: () -> Unit, play: () -> Unit, stop: () -> Unit, addStep: () -> Unit, rename: () -> Unit,
    direction: (Int, String) -> Unit
) {
    var rinkExpanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Ледовая площадка", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold); Text("Удерживай фигуриста, затем перетаскивай", color = c.muted, fontSize = 11.sp) }
            FilterChip(threeD, toggle3d, label = { Text(if (threeD) "3D" else "2D") }, leadingIcon = { Icon(Icons.Default.ViewInAr, null) })
            IconButton(onClick = { rinkExpanded = true }) { Icon(Icons.Default.Fullscreen, "Открыть площадку на весь экран", tint = c.text) }
            IconButton(onClick = rename) { Icon(Icons.Default.Edit, "Переименовать", tint = c.text) }
        }
        Rink(c, people, frames, selected, threeD, select, move, Modifier.fillMaxWidth().height(600.dp))
        if (rinkExpanded) Dialog(onDismissRequest = { rinkExpanded = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Surface(Modifier.fillMaxSize().padding(8.dp), shape = RoundedCornerShape(22.dp), color = c.bg) {
                Column(Modifier.fillMaxSize().padding(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Ледовая площадка", color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        FilterChip(threeD, toggle3d, label = { Text(if (threeD) "3D" else "2D") }, leadingIcon = { Icon(Icons.Default.ViewInAr, null) })
                        IconButton(onClick = { rinkExpanded = false }) { Icon(Icons.Default.Close, "Закрыть", tint = c.text) }
                    }
                    Text("Удерживай фигуриста и веди пальцем", color = c.muted, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    Rink(c, people, frames, selected, threeD, select, move, Modifier.fillMaxWidth().weight(1f))
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = add, modifier = Modifier.weight(1f)) { Icon(Icons.Default.PersonAdd, null); Text("Добавить") }
                        FilledTonalButton(onClick = remove, enabled = chosen != null, modifier = Modifier.weight(1f)) { Icon(Icons.Default.PersonRemove, null); Text("Удалить выбранного") }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            FilledTonalButton(onClick = add, modifier = Modifier.weight(1f)) { Icon(Icons.Default.PersonAdd, null); Text("Фигурист") }
            FilledTonalButton(onClick = remove, enabled = chosen != null, modifier = Modifier.weight(1f)) { Icon(Icons.Default.PersonRemove, null); Text("Удалить") }
        }
        if (chosen != null) {
            Card(colors = CardDefaults.cardColors(containerColor = c.panel), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    Text(chosen.name, color = c.text, fontWeight = FontWeight.SemiBold)
                    Text("Направление", color = c.muted, fontSize = 10.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("Вперёд", "Назад", "Вращение", "Дуга").forEach { d ->
                            FilterChip(chosen.direction == d, { direction(chosen.id, d) }, label = { Text(d, fontSize = 9.sp) })
                        }
                    }
                }
            }
        }
        MusicPanel(c, bpm, setBpm, audio)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Шаг " + (step + 1) + " / " + count, color = c.muted, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = addStep) { Icon(Icons.Default.Add, null); Text("Шаг") }
            Spacer(Modifier.width(6.dp))
            Button(onClick = play, enabled = !playing) { Icon(Icons.Default.PlayArrow, null); Text("Воспроизвести") }
            if (playing) OutlinedButton(onClick = stop) { Icon(Icons.Default.Stop, null); Text("Стоп") }
        }
    }
}

@Composable
private fun Rink(c: Palette, people: List<Person>, frames: List<Frame>, selected: Int, threeD: Boolean, select: (Int) -> Unit, move: (Int, Float, Float) -> Unit, modifier: Modifier) {
    val latestPeople by rememberUpdatedState(people)
    val latestSelected by rememberUpdatedState(selected)
    val latestSelect by rememberUpdatedState(select)
    val latestMove by rememberUpdatedState(move)
    if (threeD) {
        val context = LocalContext.current
        var glView by remember { mutableStateOf<OpenGlRinkView?>(null) }
        DisposableEffect(glView) {
            glView?.onResume()
            onDispose { glView?.onPause() }
        }
        Box(modifier.clip(RoundedCornerShape(20.dp)).border(1.dp, c.accent.copy(alpha = .4f), RoundedCornerShape(20.dp))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var previousCentroidX = 0f
                    var previousDistance = 0f
                    var multiTouchStarted = false
                    var activeId = -1
                    var dragging = false
                    val longPress = awaitLongPressOrCancellation(down.id)
                    if (longPress != null) {
                        val nx = (longPress.position.x / size.width).coerceIn(0f, 1f)
                        val ny = (longPress.position.y / size.height).coerceIn(0f, 1f)
                        val nearest = latestPeople.minByOrNull { hypot((it.x - nx).toDouble(), (it.y - ny).toDouble()) }
                        activeId = if (nearest != null && hypot((nearest.x - nx).toDouble(), (nearest.y - ny).toDouble()) <= .16) nearest.id else -1
                        if (activeId > 0) { latestSelect(activeId); dragging = true; longPress.consume() }
                    }
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.size >= 2) {
                            val first = pressed[0].position
                            val second = pressed[1].position
                            val centroidX = (first.x + second.x) / 2f
                            val dx = first.x - second.x
                            val dy = first.y - second.y
                            val distance = kotlin.math.sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
                            if (multiTouchStarted) {
                                glView?.renderer?.adjustCamera(
                                    yawDelta = (centroidX - previousCentroidX) * .10f,
                                    zoomDelta = ((previousDistance / distance - 1f) * 5f).coerceIn(-2f, 2f)
                                )
                            }
                            previousCentroidX = centroidX
                            previousDistance = distance
                            multiTouchStarted = true
                            event.changes.forEach { if (it.pressed) it.consume() }
                        } else {
                            multiTouchStarted = false
                            if (dragging && pressed.isNotEmpty()) {
                                val point = pressed.first().position
                                latestMove(activeId, point.x / size.width, point.y / size.height)
                                event.changes.forEach { if (it.pressed) it.consume() }
                            }
                        }
                        if (pressed.isEmpty()) break
                    }
                }
            }) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx -> OpenGlRinkView(ctx).also { glView = it } },
                update = { it.renderer.setScene(latestPeople, frames, latestSelected) }
            )
            Row(
                Modifier.align(Alignment.BottomEnd).padding(9.dp)
                    .clip(RoundedCornerShape(14.dp)).background(Color(0xCC101820)).padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { glView?.renderer?.adjustCamera(yawDelta = -12f) }, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Default.RotateLeft, "Повернуть влево", tint = Color.White)
                }
                IconButton(onClick = { glView?.renderer?.adjustCamera(yawDelta = 12f) }, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Default.RotateRight, "Повернуть вправо", tint = Color.White)
                }
                IconButton(onClick = { glView?.renderer?.adjustCamera(zoomDelta = -1.5f) }, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Default.ZoomIn, "Приблизить", tint = Color.White)
                }
                IconButton(onClick = { glView?.renderer?.adjustCamera(zoomDelta = 1.5f) }, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Default.ZoomOut, "Отдалить", tint = Color.White)
                }
                IconButton(onClick = { glView?.renderer?.resetCamera() }, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Default.CenterFocusStrong, "Сбросить ракурс", tint = Color.White)
                }
            }
        }
    } else {
        Canvas(modifier.clip(RoundedCornerShape(20.dp)).background(c.ice).border(1.dp, c.accent.copy(alpha = .4f), RoundedCornerShape(20.dp))
            .pointerInput(Unit) {
                var active = selected
                detectDragGesturesAfterLongPress(onDragStart = { point ->
                    val nearest = latestPeople.minByOrNull { hypot((it.x * size.width - point.x).toDouble(), (it.y * size.height - point.y).toDouble()) }
                    val hitRadius = 72.dp.toPx()
                    active = if (nearest != null && hypot((nearest.x * size.width - point.x).toDouble(), (nearest.y * size.height - point.y).toDouble()) <= hitRadius) nearest.id else -1
                    if (active > 0) latestSelect(active)
                }, onDrag = { change, _ ->
                    change.consume()
                    if (active > 0) latestMove(active, change.position.x / size.width, change.position.y / size.height)
                })
            }) {
            val w = size.width; val h = size.height; val line = Color(0xFF8AB8CB)
            drawRoundRect(Color(0xFFEAF7FC), cornerRadius = androidx.compose.ui.geometry.CornerRadius(22f))
            drawRoundRect(line, Offset(w * .035f, h * .04f), androidx.compose.ui.geometry.Size(w * .93f, h * .92f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(26f), style = Stroke(3f))
            drawLine(line, Offset(w * .035f, h * .5f), Offset(w * .965f, h * .5f), 2f)
            drawCircle(line, 2f, Offset(w * .5f, h * .5f), style = Stroke(2f))
            drawCircle(line, h * .105f, Offset(w * .5f, h * .5f), style = Stroke(2f))
            drawLine(line.copy(alpha = .5f), Offset(w * .33f, h * .04f), Offset(w * .33f, h * .96f), 1.5f)
            drawLine(line.copy(alpha = .5f), Offset(w * .67f, h * .04f), Offset(w * .67f, h * .96f), 1.5f)
            val ids = frames.flatMap { it.people }.map { it.id }.distinct()
            ids.forEach { id ->
                val route = frames.mapNotNull { frame -> frame.people.firstOrNull { it.id == id } }
                for (i in 0 until route.lastIndex) {
                    val a = route[i]; val b = route[i + 1]
                    drawLine(Color(a.color).copy(alpha = .38f), Offset(w * a.x, h * a.y), Offset(w * b.x, h * b.y), 4f, cap = StrokeCap.Round)
                }
            }
            people.forEach { s ->
                val x = w * s.x; val y = h * s.y
                val radius = if (s.id == selected) 29f else 25f
                drawOval(Color(0x55000000), Offset(x - 20f, y + 16f), androidx.compose.ui.geometry.Size(40f, 12f))
                drawCircle(Color(s.color).copy(alpha = .22f), radius * 1.45f, Offset(x, y))
                drawCircle(Color(s.color), radius, Offset(x, y))
                drawCircle(Color.White.copy(alpha = .9f), radius, Offset(x, y), style = Stroke(if (s.id == selected) 3f else 1.5f))
                drawCircle(Color(0xFFFFE0BD), 5.5f, Offset(x, y - 9f))
                drawLine(Color.White, Offset(x, y - 3f), Offset(x, y + 10f), 3f, cap = StrokeCap.Round)
                drawLine(Color.White, Offset(x - 10f, y + 1f), Offset(x + 10f, y - 4f), 2.5f, cap = StrokeCap.Round)
                drawLine(Color.White, Offset(x, y + 9f), Offset(x - 8f, y + 19f), 2.5f, cap = StrokeCap.Round)
                drawLine(Color.White, Offset(x, y + 9f), Offset(x + 8f, y + 19f), 2.5f, cap = StrokeCap.Round)
                drawContext.canvas.nativeCanvas.drawText(s.name.take(14), x, y + 38f,
                    android.graphics.Paint().apply { color = android.graphics.Color.DKGRAY; textSize = 25f; textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true })
            }
        }
    }
}

private class OpenGlRinkView(context: Context) : GLSurfaceView(context) {
    val renderer = Rink3DRenderer()
    init {
        setEGLContextClientVersion(2)
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
        preserveEGLContextOnPause = true
    }
}

private class Rink3DRenderer : GLSurfaceView.Renderer {
    @Volatile private var people: List<Person> = emptyList()
    @Volatile private var frames: List<Frame> = emptyList()
    @Volatile private var selected: Int = -1
    private var program = 0
    private var positionHandle = 0
    private var mvpHandle = 0
    private var colorHandle = 0
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)
    private val temp = FloatArray(16)
    private val sphere = makeSphere()
    @Volatile private var cameraYaw = 0f
    @Volatile private var cameraDistance = 17f
    fun adjustCamera(yawDelta: Float = 0f, zoomDelta: Float = 0f) {
        cameraYaw = (cameraYaw + yawDelta).coerceIn(-65f, 65f)
        cameraDistance = (cameraDistance + zoomDelta).coerceIn(11f, 25f)
    }
    fun resetCamera() {
        cameraYaw = 0f
        cameraDistance = 17f
    }
    private val vertexShader = """
        uniform mat4 uMvp;
        attribute vec3 aPosition;
        void main() { gl_Position = uMvp * vec4(aPosition, 1.0); }
    """
    private val fragmentShader = """
        precision mediump float;
        uniform vec4 uColor;
        void main() { gl_FragColor = uColor; }
    """

    fun setScene(newPeople: List<Person>, newFrames: List<Frame>, selectedId: Int) {
        people = newPeople.toList()
        frames = newFrames.toList()
        selected = selectedId
    }

    override fun onSurfaceCreated(gl: javax.microedition.khronos.opengles.GL10?, config: javax.microedition.khronos.egl.EGLConfig?) {
        GLES20.glClearColor(0.055f, 0.10f, 0.14f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        program = GLES20.glCreateProgram()
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexShader)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentShader)
        GLES20.glAttachShader(program, vs); GLES20.glAttachShader(program, fs); GLES20.glLinkProgram(program)
        positionHandle = GLES20.glGetAttribLocation(program, "aPosition")
        mvpHandle = GLES20.glGetUniformLocation(program, "uMvp")
        colorHandle = GLES20.glGetUniformLocation(program, "uColor")
    }

    override fun onSurfaceChanged(gl: javax.microedition.khronos.opengles.GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        Matrix.perspectiveM(projection, 0, 43f, width.toFloat() / height.coerceAtLeast(1), 0.1f, 80f)
        updateCameraMatrix()
    }

    private fun updateCameraMatrix() {
        val angle = Math.toRadians(cameraYaw.toDouble())
        val distance = cameraDistance
        val eyeX = kotlin.math.sin(angle).toFloat() * distance
        val eyeY = -kotlin.math.cos(angle).toFloat() * distance
        val eyeZ = distance * .72f
        Matrix.setLookAtM(view, 0, eyeX, eyeY, eyeZ, 0f, 0f, 0f, 0f, 0f, 1f)
        Matrix.multiplyMM(vp, 0, projection, 0, view, 0)
    }

    override fun onDrawFrame(gl: javax.microedition.khronos.opengles.GL10?) {
        updateCameraMatrix()
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glUseProgram(program)
        drawPlane()
        drawRinkMarkings()
        drawRoutes()
        people.forEach { drawSkater(it) }
    }

    private fun drawPlane() {
        drawTriangles(floatArrayOf(-4f,-7f,0f, 4f,-7f,0f, 4f,7f,0f, -4f,-7f,0f, 4f,7f,0f, -4f,7f,0f), floatArrayOf(.80f,.91f,.96f,1f))
        val border = floatArrayOf(-4f,-7f,.025f, 4f,-7f,.025f, 4f,7f,.025f, -4f,7f,.025f, -4f,-7f,.025f)
        drawLines(border, floatArrayOf(.24f,.55f,.68f,1f), 5f)
    }

    private fun drawRinkMarkings() {
        val line = floatArrayOf(.35f,.62f,.72f,.9f)
        drawLines(floatArrayOf(-4f,0f,.035f, 4f,0f,.035f), line, 2.5f)
        drawLines(floatArrayOf(-1.3f,-7f,.035f, -1.3f,7f,.035f, 1.3f,7f,.035f, 1.3f,-7f,.035f), line, 2f)
        val circle = FloatArray(97 * 3)
        for (i in 0..96) {
            val a = (i / 96f) * (Math.PI * 2).toFloat()
            circle[i*3] = kotlin.math.cos(a) * 1.15f
            circle[i*3+1] = kotlin.math.sin(a) * 1.15f
            circle[i*3+2] = .04f
        }
        drawLines(circle, line, 2f)
    }

    private fun drawRoutes() {
        val ids = frames.flatMap { it.people }.map { it.id }.distinct()
        ids.forEach { id ->
            val route = frames.mapNotNull { f -> f.people.firstOrNull { it.id == id } }
            if (route.size < 2) return@forEach
            val vertices = FloatArray(route.size * 3)
            route.forEachIndexed { index, p ->
                vertices[index*3] = (p.x - .5f) * 6.7f
                vertices[index*3+1] = (p.y - .5f) * 12f
                vertices[index*3+2] = .07f
            }
            val col = color(route.first().color, .42f)
            drawLines(vertices, col, 3f)
        }
    }

    private fun drawSkater(p: Person) {
        val x = (p.x - .5f) * 6.7f
        val y = (p.y - .5f) * 12f
        val col = color(p.color, 1f)
        val highlight = if (p.id == selected) floatArrayOf(1f, .86f, .30f, 1f) else floatArrayOf(.94f,.97f,1f,1f)
        val angle = when (p.direction) {
            "Назад" -> Math.PI
            "Вращение" -> (System.nanoTime() / 1_000_000_000.0 * 2.4) % (Math.PI * 2.0)
            "Дуга" -> -Math.PI / 5.0
            else -> 0.0
        }
        fun point(localX: Float, localY: Float): Pair<Float, Float> {
            val rx = localX * kotlin.math.cos(angle) - localY * kotlin.math.sin(angle)
            val ry = localX * kotlin.math.sin(angle) + localY * kotlin.math.cos(angle)
            return Pair(x + rx.toFloat(), y + ry.toFloat())
        }
        val gait = if (p.direction == "Вращение") 0f else kotlin.math.sin(System.nanoTime() / 1_000_000_000.0 * 5.2).toFloat() * .11f
        val armLeft = point(-.29f, -.02f - gait * .45f)
        val armRight = point(.29f, .02f + gait * .45f)
        val legLeft = point(-.20f, -.16f + gait)
        val legRight = point(.20f, .16f - gait)
        val skateLeft = point(-.32f, -.22f + gait)
        val skateRight = point(.32f, .22f - gait)
        // Stylized 3D costume, head, torso, arms and skating legs.
        drawSphere(x, y, .11f, .34f, .10f, .025f, floatArrayOf(.12f,.18f,.22f,.28f))
        drawSegment(x, y, .20f, x, y, .78f, .14f, col)
        drawSphere(x, y, .58f, .18f, .22f, .30f, col)
        drawSphere(x, y, .84f, .13f, .15f, .13f, highlight)
        drawSphere(x, y, 1.13f, .19f, .19f, .19f, floatArrayOf(1f,.79f,.63f,1f))
        drawSphere(x, y - .015f, 1.29f, .19f, .16f, .07f, floatArrayOf(.12f,.15f,.19f,1f))
        drawSegment(x, y, .78f, armLeft.first, armLeft.second, .46f, .065f, highlight)
        drawSegment(x, y, .78f, armRight.first, armRight.second, .46f, .065f, highlight)
        drawSegment(x, y, .22f, legLeft.first, legLeft.second, .035f, .075f, highlight)
        drawSegment(x, y, .22f, legRight.first, legRight.second, .035f, .075f, highlight)
        drawSegment(legLeft.first, legLeft.second, .035f, skateLeft.first, skateLeft.second, .02f, .04f, floatArrayOf(.18f,.25f,.31f,1f))
        drawSegment(legRight.first, legRight.second, .035f, skateRight.first, skateRight.second, .02f, .04f, floatArrayOf(.18f,.25f,.31f,1f))
    }

    private fun drawSphere(x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float, color: FloatArray) {
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, x, y, z)
        Matrix.scaleM(model, 0, sx, sy, sz)
        drawMesh(sphere, GLES20.GL_TRIANGLES, color)
    }

    private fun drawSegment(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, radius: Float, color: FloatArray) {
        val dx = bx-ax; val dy = by-ay; val dz = bz-az
        val length = kotlin.math.sqrt(dx*dx+dy*dy+dz*dz).coerceAtLeast(.001f)
        val midX = (ax+bx)/2f; val midY = (ay+by)/2f; val midZ = (az+bz)/2f
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, midX, midY, midZ)
        Matrix.scaleM(model, 0, radius, radius, length/2f)
        // The primitive is a vertical capsule-like sphere; rotate its long axis onto the segment.
        val angle = Math.toDegrees(kotlin.math.acos((dz/length).coerceIn(-1f,1f)).toDouble()).toFloat()
        val axisX = -dy; val axisY = dx
        if (kotlin.math.abs(angle) > .1f && kotlin.math.abs(axisX)+kotlin.math.abs(axisY) > .0001f)
            Matrix.rotateM(model, 0, angle, axisX, axisY, 0f)
        drawMesh(sphere, GLES20.GL_TRIANGLES, color)
    }

    private fun drawLines(vertices: FloatArray, color: FloatArray, width: Float) {
        val buffer = java.nio.ByteBuffer.allocateDirect(vertices.size*4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
        buffer.put(vertices).position(0)
        Matrix.setIdentityM(model,0); Matrix.multiplyMM(temp,0,vp,0,model,0)
        GLES20.glUniformMatrix4fv(mvpHandle,1,false,temp,0); GLES20.glUniform4fv(colorHandle,1,color,0)
        GLES20.glLineWidth(width)
        GLES20.glEnableVertexAttribArray(positionHandle)
        GLES20.glVertexAttribPointer(positionHandle,3,GLES20.GL_FLOAT,false,0,buffer)
        GLES20.glDrawArrays(GLES20.GL_LINE_STRIP,0,vertices.size/3)
        GLES20.glDisableVertexAttribArray(positionHandle)
    }

    private fun drawTriangles(vertices: FloatArray, color: FloatArray) {
        val buffer = java.nio.ByteBuffer.allocateDirect(vertices.size*4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
        buffer.put(vertices).position(0)
        Matrix.setIdentityM(model,0); Matrix.multiplyMM(temp,0,vp,0,model,0)
        GLES20.glUniformMatrix4fv(mvpHandle,1,false,temp,0); GLES20.glUniform4fv(colorHandle,1,color,0)
        GLES20.glEnableVertexAttribArray(positionHandle)
        GLES20.glVertexAttribPointer(positionHandle,3,GLES20.GL_FLOAT,false,0,buffer)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES,0,vertices.size/3)
        GLES20.glDisableVertexAttribArray(positionHandle)
    }

    private fun drawMesh(vertices: FloatArray, mode: Int, color: FloatArray) {
        val buffer = java.nio.ByteBuffer.allocateDirect(vertices.size*4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
        buffer.put(vertices).position(0)
        Matrix.multiplyMM(temp,0,vp,0,model,0)
        GLES20.glUniformMatrix4fv(mvpHandle,1,false,temp,0); GLES20.glUniform4fv(colorHandle,1,color,0)
        GLES20.glEnableVertexAttribArray(positionHandle)
        GLES20.glVertexAttribPointer(positionHandle,3,GLES20.GL_FLOAT,false,0,buffer)
        GLES20.glDrawArrays(mode,0,vertices.size/3)
        GLES20.glDisableVertexAttribArray(positionHandle)
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader,source); GLES20.glCompileShader(shader)
        val status = IntArray(1); GLES20.glGetShaderiv(shader,GLES20.GL_COMPILE_STATUS,status,0)
        check(status[0] == GLES20.GL_TRUE) { GLES20.glGetShaderInfoLog(shader) }
        return shader
    }

    private fun color(value: Long, alpha: Float): FloatArray = floatArrayOf(
        ((value shr 16) and 255).toFloat()/255f,
        ((value shr 8) and 255).toFloat()/255f,
        (value and 255).toFloat()/255f, alpha
    )

    private fun makeSphere(): FloatArray {
        val out = ArrayList<Float>()
        val stacks = 10; val slices = 14
        for (i in 0 until stacks) {
            val p1 = Math.PI * (-.5 + i.toDouble()/stacks)
            val p2 = Math.PI * (-.5 + (i+1).toDouble()/stacks)
            for (j in 0 until slices) {
                val t1 = 2*Math.PI*j/slices; val t2 = 2*Math.PI*(j+1)/slices
                fun v(phi: Double, theta: Double) = floatArrayOf(
                    (kotlin.math.cos(phi)*kotlin.math.cos(theta)).toFloat(),
                    (kotlin.math.cos(phi)*kotlin.math.sin(theta)).toFloat(),
                    kotlin.math.sin(phi).toFloat()
                )
                val a=v(p1,t1); val b=v(p2,t1); val d=v(p1,t2); val e=v(p2,t2)
                listOf(a,b,d,d,b,e).forEach { q -> out.add(q[0]); out.add(q[1]); out.add(q[2]) }
            }
        }
        return out.toFloatArray()
    }
}

private class AudioController(private val context: Context) {
    var player by mutableStateOf<MediaPlayer?>(null)
        private set
    var audioName by mutableStateOf("Музыка не выбрана")
        private set
    var isPlaying by mutableStateOf(false)
    var duration by mutableIntStateOf(0)
        private set
    var position by mutableIntStateOf(0)

    fun load(uri: Uri) {
        try {
            try { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            player?.release()
            player = null
            isPlaying = false
            audioName = uri.lastPathSegment?.substringAfterLast('/')?.take(28) ?: "Аудиофайл выбран"
            val created = MediaPlayer.create(context, uri)
            if (created != null) {
                player = created
                duration = created.duration
                position = 0
                created.setOnCompletionListener {
                    isPlaying = false
                    position = duration
                }
            } else {
                audioName = "Не удалось открыть аудио"
                duration = 0
                position = 0
            }
        } catch (_: Exception) {
            audioName = "Ошибка загрузки аудио"
        }
    }

    fun playFromStart() {
        val current = player ?: return
        try {
            current.seekTo(0)
            position = 0
            current.start()
            isPlaying = true
        } catch (_: Exception) { isPlaying = false }
    }

    fun togglePlayback() {
        val current = player ?: return
        try {
            if (isPlaying) pause()
            else {
                if (position >= duration && duration > 0) current.seekTo(0)
                current.start()
                isPlaying = true
            }
        } catch (_: Exception) { isPlaying = false }
    }

    fun pause() {
        try { if (player?.isPlaying == true) player?.pause() } catch (_: Exception) { }
        isPlaying = false
    }

    fun seekTo(value: Int) {
        position = value.coerceIn(0, duration)
        try { player?.seekTo(position) } catch (_: Exception) { }
    }

    fun release() {
        try { player?.release() } catch (_: Exception) { }
        player = null
        isPlaying = false
    }
}

@Composable
private fun MusicPanel(c: Palette, bpm: Int, setBpm: (Int) -> Unit, audio: AudioController) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) audio.load(uri)
    }
    LaunchedEffect(audio.player, audio.isPlaying) {
        while (audio.isPlaying && audio.player != null) {
            val current = audio.player ?: break
            audio.position = try { current.currentPosition } catch (_: Exception) { audio.position }
            if (!current.isPlaying) { audio.isPlaying = false; break }
            delay(250)
        }
    }
    Card(colors = CardDefaults.cardColors(containerColor = c.panel), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.MusicNote, null, tint = c.accent)
                Spacer(Modifier.width(6.dp))
                Column(Modifier.weight(1f)) {
                    Text("Музыка программы", color = c.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(audio.audioName, color = c.muted, fontSize = 10.sp, maxLines = 1)
                }
                OutlinedButton(onClick = { picker.launch(arrayOf("audio/*")) }, contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp)) { Text("Выбрать", fontSize = 10.sp) }
                IconButton(enabled = audio.player != null, onClick = { audio.togglePlayback() }) {
                    Icon(if (audio.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, if (audio.isPlaying) "Пауза" else "Играть", tint = c.accent)
                }
            }
            if (audio.duration > 0) {
                Slider(value = audio.position.toFloat().coerceIn(0f, audio.duration.toFloat()), onValueChange = { audio.position = it.toInt() }, onValueChangeFinished = { audio.seekTo(audio.position) }, valueRange = 0f..audio.duration.toFloat())
                Text("%02d:%02d / %02d:%02d".format(audio.position / 60000, (audio.position / 1000) % 60, audio.duration / 60000, (audio.duration / 1000) % 60), color = c.muted, fontSize = 9.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Темп (BPM)", color = c.muted, fontSize = 10.sp)
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(value = bpm.toString(), onValueChange = { setBpm(it.filter(Char::isDigit).take(3).toIntOrNull() ?: bpm) }, modifier = Modifier.width(78.dp), singleLine = true, textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp))
                Text(" • Доля: " + "%.2f".format(60f / bpm) + " с", color = c.muted, fontSize = 10.sp)
            }
            Text("При запуске программы музыка начинается с начала и звучит во время последовательности шагов.", color = c.muted, fontSize = 9.sp)
        }
    }
}
@Composable
private fun Steps(c: Palette, frames: List<Frame>, current: Int, bpm: Int, select: (Int) -> Unit, add: () -> Unit, update: (Int, String, String, Int, String) -> Unit, reorder: (Int, Int) -> Unit, delete: (Int) -> Unit) {
    var editing by remember { mutableIntStateOf(-1) }
    var editTitle by remember { mutableStateOf("") }
    var editElement by remember { mutableStateOf("Переход") }
    var editDuration by remember { mutableStateOf("2000") }
    var editNote by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Последовательность", color = c.text, fontSize = 21.sp, fontWeight = FontWeight.Bold); Text(frames.size.toString() + " положений", color = c.muted, fontSize = 12.sp) }
            Button(onClick = add) { Icon(Icons.Default.Add, null); Text("Добавить") }
        }
        Spacer(Modifier.height(10.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(frames.indices.toList()) { i ->
                Card(Modifier.fillMaxWidth().clickable { select(i) }, colors = CardDefaults.cardColors(containerColor = if (i == current) c.ice else c.panel)) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(38.dp).clip(CircleShape).background(c.accent.copy(alpha = .18f)), contentAlignment = Alignment.Center) { Text((i + 1).toString(), color = c.accent, fontWeight = FontWeight.Bold) }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) { Text(frames[i].title, color = c.text, fontWeight = FontWeight.SemiBold); Text(frames[i].people.size.toString() + " фигуристов • " + frames[i].element, color = c.muted, fontSize = 12.sp); Text("%.2f с • %.1f доли • ".format(frames[i].durationMs / 1000f, frames[i].durationMs * bpm / 60000f) + frames[i].note, color = c.muted, fontSize = 10.sp, maxLines = 1) }
                        Column {
                            IconButton(enabled = i > 0, onClick = { reorder(i, i - 1) }, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.KeyboardArrowUp, "Переместить выше", tint = c.accent) }
                            IconButton(enabled = i < frames.lastIndex, onClick = { reorder(i, i + 1) }, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.KeyboardArrowDown, "Переместить ниже", tint = c.accent) }
                        }
                        Column {
                            IconButton(onClick = { editing = i; editTitle = frames[i].title; editElement = frames[i].element; editDuration = frames[i].durationMs.toString(); editNote = frames[i].note }, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.Edit, "Изменить шаг", tint = c.accent) }
                            IconButton(enabled = frames.size > 1, onClick = { delete(i) }, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.DeleteOutline, "Удалить шаг", tint = MaterialTheme.colorScheme.error) }
                        }
                        if (i == current) Icon(Icons.Default.CheckCircle, null, tint = c.accent)
                    }
                }
            }
        }
    }
    if (editing >= 0) AlertDialog(
        onDismissRequest = { editing = -1 },
        title = { Text("Параметры шага") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(editTitle, { editTitle = it }, label = { Text("Название") }, singleLine = true)
            OutlinedTextField(editElement, { editElement = it }, label = { Text("Элемент / движение") }, singleLine = true)
            OutlinedTextField(editDuration, { editDuration = it.filter(Char::isDigit).take(5) }, label = { Text("Длительность, мс") }, singleLine = true)
            OutlinedTextField(editNote, { editNote = it }, label = { Text("Заметка хореографа") })
            Text("Темп программы: $bpm BPM. Быстрые настройки длительности:", fontSize = 11.sp, color = c.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { listOf(1, 2, 4, 8).forEach { beats -> OutlinedButton(onClick = { editDuration = ((60000f / bpm) * beats).toInt().toString() }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) { Text("$beats дол.", fontSize = 10.sp) } } }
        } },
        confirmButton = { TextButton(onClick = { update(editing, editTitle.ifBlank { "Шаг " + (editing + 1) }, editElement.ifBlank { "Переход" }, editDuration.toIntOrNull() ?: 2000, editNote); editing = -1 }) { Text("Сохранить") } },
        dismissButton = { TextButton(onClick = { editing = -1 }) { Text("Отмена") } }
    )
}

private val glossary = listOf(
    Term("Дуга", "Скольжение", "Плавная линия движения по кривой на одном ребре конька."),
    Term("Тройка", "Поворот", "Поворот на одном коньке с изменением направления и ребра."),
    Term("Моухок", "Поворот", "Переход с одной ноги на другую без смены направления."),
    Term("Чоктау", "Поворот", "Переход на другую ногу со сменой ребра и направления."),
    Term("Твиззлы", "Вращение", "Серия быстрых вращений на одной ноге с продвижением по площадке."),
    Term("Спираль", "Позиция", "Скольжение на одной ноге со свободной ногой, поднятой назад или в сторону."),
    Term("Шаговая дорожка", "Композиция", "Связка шагов, поворотов и движений на льду."),
    Term("Хореографическая дорожка", "Композиция", "Последовательность выразительных движений и позиций."),
    Term("Выезд", "Прыжки", "Контролируемое продолжение скольжения после приземления."),
    Term("Перетяжка", "Скольжение", "Переход с одного ребра на другое без смены ноги."),

    // Базовая техника скольжения и положения
    Term("Наружное ребро", "Скольжение", "Скольжение на внешнем ребре одного конька."),
    Term("Внутреннее ребро", "Скольжение", "Скольжение на внутреннем ребре одного конька."),
    Term("Смена ребра", "Скольжение", "Переход с внутреннего ребра на наружное или наоборот."),
    Term("Перебежка", "Скольжение", "Последовательность толчков одной ногой через другую для набора скорости."),
    Term("Подсечка", "Скольжение", "Перекрёстное движение ног на дуге для поддержания или увеличения скорости."),
    Term("Кросс-ролл", "Скольжение", "Перекрёстный шаг с переносом веса на новую опорную ногу."),
    Term("Тройной шаг", "Скольжение", "Связка шагов с чередованием ног и рёбер."),
    Term("Шассе", "Скольжение", "Шаг, при котором свободная нога подводится к опорной, не пересекая её."),
    Term("Кросс-овер", "Скольжение", "Перекрёстный шаг для движения по дуге."),
    Term("Чистое ребро", "Скольжение", "Устойчивое скольжение без плоского положения лезвия."),
    Term("Плоское скольжение", "Скольжение", "Скольжение без выраженного наклона на внутреннее или наружное ребро."),
    Term("Торможение", "Скольжение", "Контролируемое снижение скорости и остановка."),
    Term("Переход вперёд-назад", "Скольжение", "Смена направления движения с переднего на заднее или обратно."),
    Term("Переход назад-вперёд", "Скольжение", "Смена направления движения с заднего на переднее."),
    Term("Спиральная дуга", "Позиция", "Дуга на одном ребре с вытянутой свободной ногой."),
    Term("Ласточка", "Позиция", "Положение скольжения на одной ноге с наклоном корпуса и поднятой свободной ногой."),
    Term("Гидроблейд", "Позиция", "Глубокое низкое скольжение по дуге с наклоном корпуса."),
    Term("Ина Бауэр", "Позиция", "Положение скольжения на двух ногах с разведёнными ногами и прогибом корпуса."),
    Term("Кантилевер", "Позиция", "Глубокий наклон корпуса назад или в сторону при скольжении на согнутых ногах."),
    Term("Выпад", "Позиция", "Скольжение с согнутой опорной ногой и вытянутой свободной ногой."),
    Term("Пистолетик", "Позиция", "Скольжение на одной ноге в глубоком приседе."),
    Term("Поза кораблик", "Позиция", "Скольжение на двух ногах с разведёнными коньками и согнутыми коленями."),
    // Повороты и шаги
    Term("Двойная тройка", "Поворот", "Последовательность двух поворотов тройкой."),
    Term("Скоба", "Поворот", "Поворот на одной ноге с изменением ребра и направления; след напоминает скобу."),
    Term("Крюк", "Поворот", "Поворот на одной ноге с изменением направления при сохранении ребра."),
    Term("Выкрюк", "Поворот", "Поворот на одной ноге с изменением направления и ребра; след напоминает крюк."),
    Term("Бауэр", "Поворот", "Название часто употребляется для выразительной позиции; конкретное движение определяется контекстом программы."),
    Term("Открытый моухок", "Поворот", "Вариант моухока с открытым положением свободной ноги при переносе веса."),
    Term("Закрытый моухок", "Поворот", "Вариант моухока с закрытым положением свободной ноги."),
    Term("Открытый чоктау", "Поворот", "Чоктау с открытым положением свободной ноги при смене ноги, ребра и направления."),
    Term("Закрытый чоктау", "Поворот", "Чоктау с закрытым положением свободной ноги при смене ноги, ребра и направления."),
    Term("Шаги на зубцах", "Поворот", "Шаговые движения с использованием зубцов конька."),
    Term("Поворот на двух ногах", "Поворот", "Изменение направления вращением на двух коньках."),
    Term("Перекидной шаг", "Поворот", "Шаговый переход с переносом веса и сменой направления."),
    Term("Твизн", "Поворот", "Быстрый поворотный шаг; терминология и классификация зависят от школы и контекста."),
    // Прыжки
    Term("Прыжок", "Прыжки", "Элемент с отрывом от льда и последующим приземлением на конёк."),
    Term("Перекидной (валлей)", "Прыжки", "Прыжок с отталкиванием с наружного ребра и приземлением на другую ногу."),
    Term("Тулуп", "Прыжки", "Зубцовый прыжок с отталкиванием зубцом свободной ноги."),
    Term("Сальхов", "Прыжки", "Рёберный прыжок с отталкиванием с внутреннего ребра."),
    Term("Риттбергер", "Прыжки", "Рёберный прыжок с отталкиванием и приземлением на одну и ту же ногу."),
    Term("Флип", "Прыжки", "Зубцовый прыжок с отталкиванием с внутреннего ребра."),
    Term("Лутц", "Прыжки", "Зубцовый прыжок с отталкиванием с наружного ребра."),
    Term("Аксель", "Прыжки", "Прыжок с отталкиванием вперёд и приземлением назад; имеет дополнительный пол-оборота."),
    Term("Каскад", "Прыжки", "Два или более прыжка, выполненных непосредственно один за другим."),
    Term("Комбинация прыжков", "Прыжки", "Связка прыжков с промежуточными шагами или движениями."),
    Term("Прыжок в пол-оборота", "Прыжки", "Прыжок с вращением на половину оборота."),
    Term("Прыжок в шпагат", "Прыжки", "Прыжок с раскрытием ног в шпагатное положение в воздухе."),
    Term("Прыжок в волчок", "Прыжки", "Прыжок с группировкой в положение сидя в воздухе."),
    // Вращения
    Term("Вращение", "Вращение", "Элемент с вращением вокруг продольной оси тела на коньке или коньках."),
    Term("Вращение стоя", "Вращение", "Вращение в вертикальном положении корпуса."),
    Term("Вращение в волчке", "Вращение", "Вращение в низком положении с согнутой опорной ногой."),
    Term("Вращение в либеле", "Вращение", "Вращение с наклоном корпуса вперёд и вытянутой назад свободной ногой."),
    Term("Заклон", "Вращение", "Вращение с прогибом корпуса назад."),
    Term("Бильман", "Вращение", "Вращение с захватом свободного конька над головой или за спиной."),
    Term("Вращение со сменой ноги", "Вращение", "Вращение, в котором фигурист переносит вращение на другую ногу."),
    Term("Комбинированное вращение", "Вращение", "Вращение с переходом между несколькими базовыми позициями."),
    Term("Прыжок во вращение", "Вращение", "Вход во вращение через прыжок."),
    Term("Смена позиции", "Вращение", "Переход из одной базовой позиции вращения в другую."),
    Term("Вход во вращение", "Вращение", "Подготовительное движение, задающее ось и скорость вращения."),
    Term("Выход из вращения", "Вращение", "Контролируемое завершение вращения с переходом к скольжению."),
    // Парное катание и танцы на льду
    Term("Поддержка", "Парное катание", "Элемент, в котором один партнёр поддерживает другого во время движения."),
    Term("Позиция поддержки", "Парное катание", "Положение партнёров и рук во время поддержки."),
    Term("Подкрутка", "Парное катание", "Парный элемент, в котором партнёр подбрасывает партнёршу для вращения в воздухе и ловит её."),
    Term("Парное вращение", "Парное катание", "Вращение партнёров вокруг общей оси."),
    Term("Парный прыжок", "Парное катание", "Прыжок, который оба партнёра выполняют согласованно."),
    Term("Выброс", "Парное катание", "Прыжок, при котором один партнёр помогает другому выполнить отталкивание."),
    Term("Синхронный прыжок", "Парное катание", "Партнёры выполняют одинаковый прыжок одновременно."),
    Term("Параллельное вращение", "Парное катание", "Партнёры вращаются рядом, сохраняя согласованность."),
    Term("Позиция киллиан", "Танцы на льду", "Танцевальная позиция, в которой партнёры стоят рядом и смотрят в одном направлении."),
    Term("Позиция закрытая", "Танцы на льду", "Партнёры расположены лицом друг к другу и удерживают контакт."),
    Term("Позиция открытая", "Танцы на льду", "Партнёры движутся рядом или под углом, сохраняя предусмотренный контакт."),
    Term("Позиция фокстрот", "Танцы на льду", "Вариант танцевального положения партнёров с характерным расположением корпуса и рук."),
    Term("Ритм-танец", "Танцы на льду", "Соревновательная часть танцев на льду с заданной музыкальной темой и требованиями сезона."),
    Term("Произвольный танец", "Танцы на льду", "Танцевальная программа с музыкальной и хореографической свободой в рамках правил."),
    Term("Танцевальная дорожка", "Танцы на льду", "Последовательность предписанных или выбранных шагов в танцевальной позиции."),
    Term("Секвенция шагов", "Танцы на льду", "Установленная последовательность шагов, исполняемая по требованиям конкретного танца."),
    Term("Паттерн-танец", "Танцы на льду", "Танец с установленной схемой шагов и рисунком на льду."),
    Term("Танцевальная поддержка", "Танцы на льду", "Поддержка, выполняемая в пределах специальных требований и ограничений танцев на льду."),
    Term("Характерный шаг", "Танцы на льду", "Шаг, являющийся частью заданного ритмического или танцевального рисунка."),
    Term("Скользящий шаг", "Танцы на льду", "Шаг с непрерывным скольжением и переносом веса."),
    // Термины программы и судейства
    Term("Компоненты программы", "Соревнования", "Оценка общего качества катания, композиции и представления программы по действующей системе."),
    Term("Техническая бригада", "Соревнования", "Специалисты, определяющие выполненные элементы и их уровни по правилам."),
    Term("Базовая стоимость", "Соревнования", "Исходная стоимость элемента до применения надбавок и снижений."),
    Term("GOE", "Соревнования", "Оценка качества исполнения элемента, которая повышает или снижает его итоговую стоимость."),
    Term("Уровень элемента", "Соревнования", "Уровень сложности, присваиваемый элементу по набору требуемых характеристик."),
    Term("Повтор", "Соревнования", "Повторное выполнение прыжка или другого элемента, учитываемое по правилам сезона."),
    Term("Недокрут", "Соревнования", "Недостаточный оборот прыжка относительно требуемого количества."),
    Term("Перекрут", "Соревнования", "Избыточное вращение относительно требуемого количества оборотов."),
    Term("Падение", "Соревнования", "Соревновательное нарушение устойчивости с предусмотренными правилами последствиями."),
    Term("Дорожка шагов", "Соревнования", "Элемент программы, состоящий из разнообразных шагов и поворотов."),
    Term("Хореографическая последовательность", "Соревнования", "Последовательность движений, определяемая требованиями текущих правил."),
    Term("Переходы", "Композиция", "Связующие движения между основными элементами программы."),
    Term("Акцент", "Композиция", "Выделенное музыкальное или двигательное событие в хореографии."),
    Term("Фразировка", "Композиция", "Организация движений в соответствии с музыкальными фразами."),
    Term("Музыкальность", "Композиция", "Согласование движений, ритма и характера катания с музыкой."),
    Term("Рисунок программы", "Композиция", "Общая траектория и распределение движений по ледовой площадке."),
    Term("Хореографический образ", "Композиция", "Единая художественная идея, выраженная движениями и построениями."),

    Term("Линейный блок", "Синхронное катание", "Несколько параллельных линий движутся вместе по прямой траектории.", "Команда образует несколько параллельных рядов. Все ряды перемещаются в одном направлении, сохраняя интервалы, геометрию и синхронность шагов."),
    Term("Поворотный блок", "Синхронное катание", "Блок вращается вокруг общей точки или оси.", "Параллельные линии сохраняют структуру, но вся формация поворачивается вокруг центра. Важно, чтобы ряды не теряли параллельность и расстояния."),
    Term("Закрытый блок", "Синхронное катание", "Блок с замкнутой и компактной конфигурацией.", "Фигуристы образуют компактный блок с чёткими рядами и интервалами. Термин описывает конфигурацию, а не отдельный обязательный элемент для всех категорий."),
    Term("Открытый блок", "Синхронное катание", "Блок с более свободной конфигурацией рядов.", "Ряды блока расположены свободнее и могут иметь увеличенные интервалы. Конкретные требования зависят от правил элемента и сезона."),
    Term("Линейная линия", "Синхронное катание", "Одна или несколько линий перемещаются по прямой.", "Фигуристы выстраиваются в один или несколько рядов и перемещаются как единое целое по прямой траектории."),
    Term("Поворотная линия", "Синхронное катание", "Линия меняет ориентацию, поворачиваясь как единая формация.", "Ряд фигуристов поворачивается вокруг выбранной точки или оси, сохраняя согласованное движение."),
    Term("Художественная линия", "Синхронное катание", "Линейное построение с акцентом на выразительность.", "Линия используется как основа художественного рисунка: фигуристы согласованно выполняют движения корпуса, рук, шаги и смены направления."),
    Term("Круг", "Синхронное катание", "Фигуристы равномерно располагаются по окружности.", "Команда формирует окружность с равными интервалами. Круг может вращаться, перемещаться по площадке или входить в состав комбинированного построения."),
    Term("Вращающийся круг", "Синхронное катание", "Круг вращается вокруг собственного центра.", "Фигуристы сохраняют окружность и одновременно движутся вокруг её центра. Важно удерживать равные расстояния между участниками."),
    Term("Перемещающийся круг", "Синхронное катание", "Круг движется по площадке, сохраняя форму.", "Окружность целиком перемещается по льду. Команда должна одновременно контролировать общий путь и расстояния внутри формации."),
    Term("Художественный круг", "Синхронное катание", "Круг с выразительными движениями и вариациями рисунка.", "Круг становится частью художественной композиции: фигуристы могут согласованно менять позиции и движения, сохраняя читаемость построения."),
    Term("Колесо", "Синхронное катание", "Линии фигуристов расходятся лучами от общего центра.", "Фигуристы образуют спицы колеса. Построение может вращаться вокруг центра или перемещаться по площадке."),
    Term("Вращающееся колесо", "Синхронное катание", "Колесо вращается вокруг общего центра.", "Лучи колеса поворачиваются вокруг центральной точки. Нужно сохранять равномерность лучей и согласованность движения."),
    Term("Перемещающееся колесо", "Синхронное катание", "Колесо перемещается по льду, сохраняя радиальную форму.", "Вся формация движется по траектории, одновременно сохраняя лучевую структуру."),
    Term("Художественное колесо", "Синхронное катание", "Колесо используется как выразительное построение.", "Радиальная формация дополняется согласованными художественными движениями и изменениями рисунка."),
    Term("Пересечение", "Синхронное катание", "Две или более группы проходят через общую зону.", "Команды или линии сближаются, проходят точку пересечения и расходятся. Важны расчёт траекторий, равномерность и сохранение контроля."),
    Term("Пересечение под углом", "Синхронное катание", "Линии пересекаются под заданным углом.", "Две линии движутся навстречу друг другу по диагональным траекториям и пересекаются в общей зоне."),
    Term("V-образное пересечение", "Синхронное катание", "Линии сходятся к оси пересечения с противоположных сторон.", "Формации направляются к общей оси под углом, образуя V-образный рисунок. После прохождения точки пересечения фигуристы продолжают движение по своим траекториям."),
    Term("Пересечение типа Whip", "Синхронное катание", "Линии начинают сближение по кривым траекториям.", "Линии движутся по дугам, затем выравниваются перед зоной пересечения. Это специальный тип пересечения, применимость которого зависит от действующих правил."),
    Term("Пересечение с точкой пересечения", "Синхронное катание", "Вариант пересечения с выделенной точкой прохождения.", "В центре элемента выделяется точка, через которую проходят фигуристы. В правилах ISU точка пересечения может учитываться как дополнительная характеристика."),
    Term("Смешанный элемент", "Синхронное катание", "Два или более разных построения взаимодействуют одновременно.", "Например, круг и линия или блок и колесо взаимодействуют, пересекаются, движутся зеркально или соединяются. Важны различимость и одновременное выполнение формаций."),
    Term("Элемент перемещения", "Синхронное катание", "Группа выполняет связанное движение по площадке.", "Команда демонстрирует свободные движения на коньках в согласованной композиции. Содержание и требования определяются правилами соответствующего сезона."),
    Term("Элемент без удержаний", "Синхронное катание", "Фигуристы выполняют элемент без постоянного контакта руками.", "Во время элемента участники не держатся друг за друга. Согласованность поддерживается за счёт дистанции, ориентации и общего ритма."),
    Term("Парный элемент", "Синхронное катание", "Фигуристы выполняют движения парами внутри команды.", "Участники объединяются в пары и выполняют согласованные движения. Пары остаются частью общей композиции команды."),
    Term("Групповой подъём", "Синхронное катание", "Группа выполняет поддерживаемый подъём в рамках разрешённых правил.", "Несколько участников совместно выполняют групповой подъём. Допустимые варианты, требования к безопасности и возрастные ограничения определяются правилами соревнований и должны отрабатываться только под контролем тренера."),
    Term("Творческий элемент", "Синхронное катание", "Оригинальное построение или движение, раскрывающее музыкальную идею.", "Элемент строится вокруг необычного художественного решения. Точная структура и допустимые особенности зависят от текущего регламента."),
    Term("Творческий танцевальный элемент", "Синхронное катание", "Командная танцевальная композиция на коньках.", "Фигуристы исполняют согласованную танцевальную последовательность, используя движения корпуса, рук, шаги и рисунок команды."),
    Term("Художественный элемент", "Синхронное катание", "Элемент, в котором главное — выразительность общего рисунка.", "Команда создаёт единый визуальный образ за счёт построения, музыкальности, движений и согласованности."),
    Term("Синхронное вращение", "Синхронное катание", "Команда выполняет вращения согласованно.", "Фигуристы одновременно выполняют вращательные движения, сохраняя общий ритм и организацию команды."),
    Term("Элемент твиззлов", "Синхронное катание", "Команда выполняет согласованную серию твиззлов.", "Фигуристы выполняют твиззлы в едином ритме и по согласованному рисунку. Важны синхронность, контроль оси и согласованное продвижение."),
    Term("Групповой элемент", "Синхронное катание", "Общее название элемента, выполняемого группой фигуристов.", "Командное движение может включать формацию, взаимодействие подгрупп или совместную композицию. Это описательная категория, а не отдельный универсальный обязательный элемент."),
    Term("Переход между формациями", "Синхронное катание", "Команда перестраивается из одного построения в другое.", "Фигуристы меняют расположение, например переходят из линии в круг или из блока в колесо. Переход должен быть непрерывным и организованным."),
    Term("Зеркальное движение", "Синхронное катание", "Две части команды повторяют движения зеркально.", "Подгруппы выполняют похожие движения в противоположных направлениях или симметричных позициях."),
    Term("Подгруппа", "Синхронное катание", "Часть команды выполняет отдельную задачу внутри общей композиции.", "Команда делится на несколько групп, которые двигаются согласованно друг с другом и сохраняют общий рисунок программы."),
    Term("Выделяющийся фигурист (Highlighter)", "Синхронное катание", "Один или несколько участников визуально выделяются на фоне команды.", "В формате Synchro9 термин Highlighter обозначает фигуриста или небольшую группу, чьё движение контрастирует с движением основной команды, оставаясь частью общей композиции."),
    Term("Полное командное движение", "Синхронное катание", "Вся команда выполняет общий рисунок и движения.", "Все участники работают как единая группа. В формате Synchro9 это Full Team Movement; правила ограничивают использование выделяющихся подгрупп в таких движениях."),
    Term("Схема движения", "Синхронное катание", "Рисунок траектории команды на поверхности льда.", "Схема описывает, как команда использует пространство: прямые, диагонали, дуги, петли, змейки и комбинации траекторий."),
    Term("Змейка", "Синхронное катание", "Команда движется по последовательности плавных изгибов.", "Фигуристы следуют по волнообразной траектории, сохраняя интервалы и непрерывность движения."),
    Term("Диагональный проход", "Синхронное катание", "Команда пересекает площадку по диагонали.", "Формация перемещается из одной части площадки в противоположную по диагональному пути."),
    Term("Карусель", "Синхронное катание", "Вариант вращательного командного рисунка вокруг центра.", "Участники движутся по круговым траекториям вокруг общей точки. Название часто используется в хореографическом описании, а не как отдельный базовый код элемента ISU."),
    Term("Вертушка", "Синхронное катание", "Вращательное построение команды вокруг общего центра.", "Несколько линий или лучей поворачиваются вокруг центральной точки, сохраняя структуру формации."),
    Term("Мельница", "Синхронное катание", "Перестроение с вращением линий или лучей вокруг центра.", "Команда создаёт рисунок вращающихся частей, напоминающий лопасти мельницы. Это хореографическое название; точный технический тип определяется фактическим построением."),
    // Расширенный справочник тренерской, хореографической и международной терминологии.
    Term("Прогрессив", "Скольжение", "Перекрёстный шаг с переносом веса, используемый для поддержания скорости на дуге; термин часто встречается в англоязычных материалах как progressive."),
    Term("Кросс-строк", "Скольжение", "Перекрёстное движение ног с выраженным переносом веса и скольжением по дуге; конкретная техника зависит от школы и контекста упражнения."),
    Term("Свизл", "Скольжение", "Симметричное движение коньков внутрь и наружу на двух ногах, обычно с продвижением вперёд или назад."),
    Term("Фонарик", "Скольжение", "Повторяющееся разведение и сведение ног на двух коньках, создающее рисунок раскрывающихся и сходящихся дуг."),
    Term("Змейка на двух ногах", "Скольжение", "Последовательность дуг вправо и влево на двух ногах с контролем коленей и корпуса."),
    Term("Змейка на одной ноге", "Скольжение", "Последовательность дуг на одном коньке без постановки свободной ноги на лёд."),
    Term("Подводка", "Техника", "Подготовительное движение перед основным шагом или элементом, организующее положение корпуса, ребро и направление."),
    Term("Перенос веса", "Техника", "Контролируемое перемещение массы тела с одной ноги на другую без потери устойчивости и непрерывности скольжения."),
    Term("Толчок", "Техника", "Действие опорной ноги, создающее поступательное движение; качество толчка зависит от ребра, направления усилия и положения корпуса."),
    Term("Рабочая нога", "Техника", "Нога, выполняющая активное движение или задающая действие в конкретном упражнении; значение зависит от контекста."),
    Term("Опорная нога", "Техника", "Нога, на которой в данный момент выполняется основное скольжение и удерживается вес тела."),
    Term("Свободная нога", "Техника", "Нога, не несущая основной вес тела во время данного скольжения или движения."),
    Term("Положение корпуса", "Техника", "Организация осанки, наклона и поворота корпуса относительно направления движения и опорной ноги."),
    Term("Положение рук", "Техника", "Расположение рук для баланса, выразительности или соблюдения заданной позиции."),
    Term("Переход ребра", "Скольжение", "Изменение внутреннего ребра на наружное или наоборот в ходе одной дуги либо связки."),
    Term("Смена направления", "Скольжение", "Переход от движения вперёд к движению назад или наоборот с сохранением контроля и непрерывности."),
    Term("Переход на другую ногу", "Скольжение", "Перенос скольжения с одной ноги на другую в заданном направлении и на требуемом ребре."),
    Term("Рокер", "Поворот", "Поворот на одной ноге с изменением направления движения при сохранении того же ребра."),
    Term("Контр", "Поворот", "Поворот на одной ноге с изменением направления движения и ребра по установленной дуге."),
    Term("Петля", "Поворот", "Фигура на льду в форме петли, выполняемая на одном ребре с контролем размера, оси и следа."),
    Term("Скользящий поворот", "Поворот", "Поворот, при котором конёк продолжает скользить по льду, а не переставляется с опорой на зубец."),
    Term("Связующий шаг", "Шаги", "Шаг, соединяющий основные элементы программы и помогающий сохранить поток движения."),
    Term("Шаги на ребре", "Шаги", "Связка шагов, в которой акцент сделан на качестве и смене рёбер."),
    Term("Скрещённые шаги", "Шаги", "Шаги с перекрёстным переносом одной ноги относительно другой; используются для набора скорости и рисунка."),
    Term("Тройка вперёд", "Поворот", "Тройка, выполняемая при движении вперёд; направление и ребро уточняются по исходной дуге."),
    Term("Тройка назад", "Поворот", "Тройка, выполняемая при движении назад; требует контроля оси и выхода на новую дугу."),
    Term("Твиззл-серия", "Вращение", "Последовательность твиззлов, выполняемых с продвижением по льду и контролем ритма, оси и расстояния."),
    Term("Центровка", "Вращение", "Стабилизация оси вращения и положения тела, позволяющая сохранять вращение в ограниченной зоне."),
    Term("Скорость вращения", "Вращение", "Темп вращения вокруг оси; оценивается вместе с центровкой, контролем позиции и качеством исполнения."),
    Term("Позиция стоя", "Вращение", "Базовая вертикальная позиция вращения на одной ноге."),
    Term("Позиция сидя", "Вращение", "Позиция вращения с выраженным сгибанием опорной ноги и низким положением таза."),
    Term("Позиция либела", "Вращение", "Позиция вращения с наклоном корпуса вперёд и свободной ногой, вытянутой назад."),
    Term("Позиция заклон", "Вращение", "Позиция вращения с прогибом корпуса назад или в сторону в пределах контроля и правил."),
    Term("Смена ребра во вращении", "Вращение", "Изменение ребра опорного конька во время вращения, если это предусмотрено вариантом элемента."),
    Term("Прыжковый заход", "Прыжки", "Подготовительная связка и движение, приводящие к отталкиванию от льда."),
    Term("Отталкивание", "Прыжки", "Фаза прыжка, в которой фигурист создаёт вертикальный и вращательный импульс согласно технике конкретного прыжка."),
    Term("Группировка", "Прыжки", "Положение тела в полёте, помогающее выполнить требуемое вращение вокруг продольной оси."),
    Term("Ось прыжка", "Прыжки", "Воображаемая ось вращения тела в полёте; её стабильность влияет на положение в воздухе и приземление."),
    Term("Приземление", "Прыжки", "Приём веса на опорную ногу после полёта с последующим контролируемым выездом."),
    Term("Выезд на наружном ребре", "Прыжки", "Продолжение движения после приземления на наружном ребре опорного конька."),
    Term("Выезд на внутреннем ребре", "Прыжки", "Продолжение движения после приземления на внутреннем ребре опорного конька."),
    Term("Прыжковая комбинация", "Прыжки", "Два или более прыжка, соединённых непосредственно или в соответствии с правилами дисциплины."),
    Term("Прыжковая последовательность", "Прыжки", "Связь прыжков, между которыми допускаются предусмотренные правилами шаги или движения."),
    Term("Ребро флипа", "Прыжки", "Ребро опорного конька перед отталкиванием во флипе; его корректность влияет на техническую оценку."),
    Term("Ребро лутца", "Прыжки", "Наружное ребро опорной ноги перед отталкиванием в лутце; ошибка ребра может быть отмечена судьями."),
    Term("Положение на приземлении", "Прыжки", "Контроль корпуса, свободной ноги, рук и опорного ребра при завершении прыжка."),
    Term("Музыкальный счёт", "Хореография", "Система отсчёта долей и акцентов музыки для синхронизации движений и построения программы."),
    Term("Музыкальная фраза", "Хореография", "Завершённый музыкальный отрезок, который помогает организовать движение и хореографические акценты."),
    Term("Акцент движения", "Хореография", "Выделенное движение или изменение динамики, совпадающее с музыкальным или драматургическим акцентом."),
    Term("Динамика", "Хореография", "Изменение интенсивности, скорости, амплитуды и характера движения в течение программы."),
    Term("Пауза", "Хореография", "Осознанное краткое снижение или остановка движения как выразительный элемент композиции."),
    Term("Уровни движения", "Хореография", "Использование разных высот корпуса и положения тела для создания объёма и разнообразия композиции."),
    Term("Амплитуда", "Хореография", "Пространственный размах движения корпуса, рук, ног или всей формации."),
    Term("Изоляция движения", "Хореография", "Осознанное движение отдельной части тела при контроле остальных частей корпуса."),
    Term("Канон", "Хореография", "Последовательное повторение одного движения участниками с небольшим временным сдвигом."),
    Term("Унисон", "Хореография", "Одновременное выполнение одинакового движения несколькими фигуристами."),
    Term("Контраст", "Хореография", "Сопоставление разных движений, направлений, уровней или динамики для выразительного эффекта."),
    Term("Рисунок на льду", "Композиция", "Видимая траектория движения фигуриста или команды на поверхности площадки."),
    Term("Покрытие площадки", "Композиция", "Распределение траекторий по ледовой площадке с использованием её пространства."),
    Term("Перестроение", "Композиция", "Переход команды или группы из одной формации в другую."),
    Term("Интервал", "Композиция", "Расстояние между фигуристами или группами, которое требуется сохранять в построении."),
    Term("Дистанция", "Композиция", "Пространственное расстояние между участниками или объектами движения."),
    Term("Ось построения", "Композиция", "Воображаемая линия, относительно которой ориентируются участники формации."),
    Term("Диагональ площадки", "Композиция", "Траектория, проходящая через площадку по диагональному направлению."),
    Term("Длинная ось", "Композиция", "Продольная ось ледовой площадки."),
    Term("Короткая ось", "Композиция", "Поперечная ось ледовой площадки."),
    Term("Смена оси", "Композиция", "Изменение направления или ориентации рисунка относительно выбранной оси площадки."),
    Term("Синхронность", "Композиция", "Согласованность времени, ритма и характера движений участников."),
    Term("Встречное движение", "Композиция", "Движение фигуристов или групп навстречу друг другу по согласованным траекториям."),
    Term("Параллельное движение", "Композиция", "Движение участников рядом по близким или параллельным траекториям."),
    Term("Спиральный рисунок", "Композиция", "Построение или траектория, постепенно закручивающаяся вокруг центра или оси."),
    Term("Серпантин", "Композиция", "Непрерывная волнообразная траектория с последовательными изменениями направления."),
    Term("Переплетение", "Композиция", "Взаимное прохождение траекторий или групп с сохранением заранее заданного рисунка."),
    Term("Смена мест", "Композиция", "Обмен позициями между участниками или группами в процессе перестроения."),
    Term("Формация", "Синхронное катание", "Организованное пространственное построение команды на льду."),
    Term("Линейный элемент", "Синхронное катание", "Элемент, построенный на одной или нескольких линиях; официальные варианты и требования задаются правилами сезона."),
    Term("Поворотный элемент", "Синхронное катание", "Элемент с вращением формации вокруг центра или оси; конкретная структура определяется правилами."),
    Term("Вращающийся элемент", "Синхронное катание", "Элемент с вращением круга или колеса вокруг общего центра."),
    Term("Перемещающийся элемент", "Синхронное катание", "Элемент, в котором круг или колесо перемещается по площадке, сохраняя конфигурацию."),
    Term("Move Element", "Синхронное катание", "Официальное название элемента движений свободного катания в синхронном катании; содержание и особенности зависят от категории и сезона."),
    Term("No Hold Element", "Синхронное катание", "Элемент без удержаний между фигуристами; тип формации и требуемые особенности устанавливаются правилами сезона."),
    Term("Intersection Element", "Синхронное катание", "Элемент пересечения, в котором линии или группы проходят через общую зону по заданной схеме."),
    Term("Point of Intersection", "Синхронное катание", "Точка или зона пересечения траекторий, учитываемая в отдельных вариантах элемента по правилам."),
    Term("Pivoting Element", "Синхронное катание", "Поворотный элемент, в котором формация вращается вокруг центра."),
    Term("Traveling Element", "Синхронное катание", "Элемент перемещения формации по площадке с сохранением заданной структуры."),
    Term("Synchronized Spin Element", "Синхронное катание", "Синхронное вращение команды, выполняемое по требованиям соответствующей категории и сезона."),
    Term("Twizzle Element", "Синхронное катание", "Командный элемент твиззлов с требованиями к синхронности и конфигурации."),
    Term("Artistic Element", "Синхронное катание", "Элемент, в котором акцент сделан на художественном содержании и заданных технических условиях."),
    Term("Creative Element", "Синхронное катание", "Творческий элемент с установленными правилами характеристиками и ограничениями."),
    Term("Group Lift Element", "Синхронное катание", "Групповой элемент поддержки, допустимость и условия которого определяются действующими правилами и категорией."),
    Term("Pair Element", "Синхронное катание", "Элемент, в котором фигуристы выполняют парные действия в составе команды."),
    Term("Mixed Element", "Синхронное катание", "Элемент, сочетающий разные формации или типы движения в рамках установленных требований."),
    Term("Connections", "Синхронное катание", "Связующие участки внутри элементов, между элементами, на входах и выходах из них."),
    Term("Features", "Синхронное катание", "Технические особенности, повышающие сложность элемента; перечень и условия зачёта публикуются ISU."),
    Term("Additional Features", "Синхронное катание", "Дополнительные особенности элемента, которые учитываются по конкретным требованиям ISU."),
    Term("Configuration", "Синхронное катание", "Количество линий, лучей или кругов в формации элемента."),
    Term("Axis of Intersection", "Синхронное катание", "Ось или зона, в которой фигуристы проходят друг через друга при выполнении пересечения."),
    Term("Change of Axis", "Синхронное катание", "Изменение оси движения или рисунка команды: продольной, поперечной, диагональной или непрерывной."),
    Term("Weaving", "Синхронное катание", "Волнообразное переплетение траекторий участников или групп."),
    Term("Interlocking", "Синхронное катание", "Взаимное переплетение линий или групп в едином рисунке."),
    Term("Syncopation", "Синхронное катание", "Ритмическое смещение движений относительно основного музыкального пульса."),
    Term("Stationary Pattern", "Синхронное катание", "Рисунок, выполняемый преимущественно на месте без значительного перемещения формации."),
    Term("Full Team Movement", "Синхронное катание", "Движение, которое команда выполняет как единое целое; требования к одинаковости движений задаются форматом и правилами."),
    Term("Highlighter", "Синхронное катание", "Один фигурист или небольшая группа, чьё движение намеренно выделяется на фоне команды, оставаясь частью общего рисунка."),
    Term("Subgroup", "Синхронное катание", "Подгруппа участников, выполняющая отдельную часть композиции; минимальный состав и зачёт зависят от действующих правил."),
    Term("Synchro9", "Синхронное катание", "Формат синхронного катания с девятью участниками на льду; имеет собственные требования и терминологию ISU."),
    Term("Прочёс (тренерский термин)", "Терминология тренеров", "Разговорное название, значение которого может различаться между школами и тренерами. Чтобы не закреплять неверную технику, точное определение нужно уточнить у пользователя."),
    Term("Rocker", "Поворот", "Англоязычное название поворота «рокер»."),
    Term("Counter", "Поворот", "Англоязычное название поворота «контр»."),
    Term("Bracket", "Поворот", "Англоязычное название поворота «скоба»."),
    Term("Choctaw", "Поворот", "Англоязычное название перехода «чоктау»."),
    Term("Mohawk", "Поворот", "Англоязычное название перехода «моухок»."),
    Term("Three-turn", "Поворот", "Англоязычное название поворота «тройка»."),

    // Практический словарь тренерской работы: команды, анализ техники, планирование и хореография.
    Term("Термины тренерской работы", "Терминология тренеров", "Общее название профессиональных слов и команд, которыми тренер описывает технику, качество исполнения и организацию занятия."),
    Term("Подводящее упражнение", "Терминология тренеров", "Упражнение, которое отдельно отрабатывает часть сложного движения и подготавливает спортсмена к целому элементу."),
    Term("Имитация", "Терминология тренеров", "Выполнение движения или его последовательности без полного исполнения элемента; помогает разобрать координацию и порядок действий."),
    Term("Разножка", "Терминология тренеров", "Разговорное обозначение упражнения или движения с попеременной работой ног; точный вариант зависит от задания тренера."),
    Term("Проработка", "Терминология тренеров", "Целенаправленная повторная отработка конкретной детали элемента, шага или программы."),
    Term("Накат", "Терминология тренеров", "Разговорное обозначение качества и продолжительности свободного скольжения после толчка."),
    Term("Прокат", "Терминология тренеров", "Исполнение программы или её части целиком, обычно без остановок, чтобы оценить связность и выносливость."),
    Term("Прогон", "Терминология тренеров", "Полное исполнение программы в тренировочном режиме с фиксацией ошибок и замечаний."),
    Term("Контрольный прокат", "Терминология тренеров", "Прокат в условиях, приближённых к соревновательным, для оценки готовности и стабильности."),
    Term("Раскатка", "Терминология тренеров", "Начальная часть занятия для привыкания ко льду и постепенного включения в работу."),
    Term("Заминка", "Терминология тренеров", "Спокойная завершающая часть тренировки для постепенного снижения интенсивности нагрузки."),
    Term("Подводка к элементу", "Терминология тренеров", "Последовательность движений перед элементом, которая помогает подготовить скорость, направление, положение тела и ритм."),
    Term("Заход", "Терминология тренеров", "Часть элемента до основного действия: подготовка, траектория и вход в прыжок, вращение или дорожку."),
    Term("Выход", "Терминология тренеров", "Завершающая часть элемента и переход к последующему скольжению или следующему движению."),
    Term("Выездная дуга", "Терминология тренеров", "Дуга скольжения после приземления прыжка; оценивается по устойчивости, ребру, длине и контролю."),
    Term("Раскрытие", "Терминология тренеров", "Переход из группировки к подготовке приземления в прыжке."),
    Term("Ось", "Терминология тренеров", "Воображаемая линия, вокруг которой организовано вращение тела или движение; стабильность оси помогает контролировать элемент."),
    Term("Центр тяжести", "Терминология тренеров", "Условная точка приложения равнодействующей силы тяжести тела; тренер использует понятие для объяснения баланса и переноса веса."),
    Term("Баланс", "Терминология тренеров", "Способность сохранять управляемое положение тела на коньке во время скольжения, поворотов и элементов."),
    Term("Стабильность", "Терминология тренеров", "Повторяемость качественного исполнения элемента без существенных колебаний техники от попытки к попытке."),
    Term("Чистота исполнения", "Терминология тренеров", "Техническая аккуратность элемента: контроль рёбер, положения тела, опоры, траектории и завершения."),
    Term("Реберность", "Терминология тренеров", "Качество выраженного и контролируемого скольжения на внутреннем или наружном ребре."),
    Term("Глубина ребра", "Терминология тренеров", "Степень наклона конька на ребро; оценивается вместе с контролем дуги и устойчивостью."),
    Term("Плоскость", "Терминология тренеров", "Положение лезвия без выраженного наклона на внутреннее или наружное ребро."),
    Term("Связность", "Терминология тренеров", "Непрерывность программы и переходов между элементами без лишних остановок и потери движения."),
    Term("Поток движения", "Терминология тренеров", "Непрерывное развитие движения по льду с сохранением скорости и логики переходов."),
    Term("Ритмичность", "Терминология тренеров", "Точное и устойчивое следование музыкальному пульсу и заданному ритмическому рисунку."),
    Term("Линия тела", "Терминология тренеров", "Визуальная организация корпуса, рук, ног и головы, создающая цельный силуэт."),
    Term("Подача", "Терминология тренеров", "Манера представления движения или программы зрителю; включает выразительность, направленность и характер."),
    Term("Акцентировка", "Терминология тренеров", "Выделение определённых музыкальных долей или событий движением, позой либо сменой динамики."),
    Term("Кульминация", "Терминология тренеров", "Наиболее напряжённый или выразительный момент программы, к которому подводит композиция."),
    Term("Развитие программы", "Терминология тренеров", "Постепенное изменение движения, рисунка и эмоциональной интенсивности от начала к завершению."),
    Term("Заполнение льда", "Терминология тренеров", "Распределение движений по всей площадке без неоправданного скопления в одной зоне."),
    Term("Траектория", "Терминология тренеров", "Линия, по которой движется фигурист или группа; может быть прямой, дуговой, круговой или комбинированной."),
    Term("Ориентир", "Терминология тренеров", "Заметная точка или линия на площадке, используемая для контроля траектории и построения."),
    Term("Метка", "Терминология тренеров", "Заранее выбранная точка на льду или музыкальный момент, к которому привязывают движение."),
    Term("Разметка программы", "Терминология тренеров", "Схема расположения элементов, переходов и ориентиров по времени и пространству."),
    Term("Счёт", "Терминология тренеров", "Условный отсчёт долей музыки, помогающий синхронизировать движения и запоминать последовательность."),
    Term("Восьмёрка", "Терминология тренеров", "Музыкальный или тренировочный отсчёт из восьми долей; также название рисунка в форме цифры восемь."),
    Term("Темп", "Терминология тренеров", "Скорость музыкального пульса или выполнения движения, обычно выражаемая количеством долей в минуту."),
    Term("Съёмка проката", "Терминология тренеров", "Видеозапись исполнения для последующего анализа техники, рисунка и стабильности."),
    Term("Разбор проката", "Терминология тренеров", "Анализ записи или исполнения с выделением удачных решений, ошибок и приоритетов дальнейшей работы."),
    Term("Коррекция", "Терминология тренеров", "Изменение конкретной детали техники или композиции на основе наблюдения и обратной связи."),
    Term("Обратная связь", "Терминология тренеров", "Краткое и конкретное сообщение спортсмену о том, что получилось и что следует изменить."),
    Term("Техническая ошибка", "Терминология тренеров", "Отклонение от требуемого способа выполнения движения или элемента."),
    Term("Срыв", "Терминология тренеров", "Разговорное обозначение неудачного или прерванного исполнения элемента; конкретная причина уточняется отдельно."),
    Term("Потеря ребра", "Терминология тренеров", "Непреднамеренный переход на другое ребро или на плоское скольжение там, где требовалось сохранить заданное."),
    Term("Потеря оси", "Терминология тренеров", "Отклонение вращения или прыжкового движения от контролируемой оси."),
    Term("Недокрут прыжка", "Терминология тренеров", "Недостаточное количество оборота к моменту приземления; официальная оценка определяется правилами и технической бригадой."),
    Term("Выезд на двух ногах", "Терминология тренеров", "Приземление или завершение движения с опорой на оба конька вместо требуемого контроля на одной ноге."),
    Term("Подсадка", "Терминология тренеров", "Разговорное обозначение чрезмерного сгибания опорной ноги или проседания корпуса; точный смысл зависит от замечания тренера."),
    Term("Зажатость", "Терминология тренеров", "Излишнее мышечное напряжение, ограничивающее свободу и плавность движения."),
    Term("Закрепощение плеч", "Терминология тренеров", "Избыточное напряжение плечевого пояса, мешающее свободной работе рук и корпуса."),
    Term("Раннее раскрытие", "Терминология тренеров", "Преждевременный выход из группировки или подготовительного положения до завершения требуемого действия."),
    Term("Запоздалый толчок", "Терминология тренеров", "Толчковое действие, выполненное позже необходимого момента в структуре движения."),
    Term("Переразворот", "Терминология тренеров", "Избыточный поворот корпуса или плеч относительно требуемого направления; термин разговорный."),
    Term("Недоворот", "Терминология тренеров", "Недостаточный поворот корпуса, конька или элемента относительно заданного направления."),
    Term("Срыв захода", "Терминология тренеров", "Потеря заданной траектории или подготовительного ритма до начала основного элемента."),
    Term("Повторная попытка", "Терминология тренеров", "Новое выполнение элемента после предыдущей попытки для проверки или закрепления корректировки."),
    Term("Серия", "Терминология тренеров", "Несколько повторений упражнения или элемента, объединённых одной тренировочной задачей."),
    Term("Подход", "Терминология тренеров", "Одна организованная серия выполнения упражнения с заданным числом повторов или временем."),
    Term("Объём нагрузки", "Терминология тренеров", "Общее количество выполненной тренировочной работы за занятие или период."),
    Term("Интенсивность нагрузки", "Терминология тренеров", "Степень напряжённости тренировочной работы, например по скорости, усилию или сложности."),
    Term("Пауза отдыха", "Терминология тренеров", "Запланированный промежуток восстановления между повторениями, подходами или упражнениями."),
    Term("Специальная физическая подготовка", "Терминология тренеров", "Развитие физических качеств, непосредственно связанных с требованиями фигурного катания."),
    Term("Общая физическая подготовка", "Терминология тренеров", "Развитие базовых физических качеств и двигательной подготовленности."),
    Term("ОФП", "Терминология тренеров", "Сокращение названия «общая физическая подготовка»."),
    Term("СФП", "Терминология тренеров", "Сокращение названия «специальная физическая подготовка»."),
    Term("Хореографическая подготовка", "Терминология тренеров", "Работа над пластикой, координацией, музыкальностью, линиями тела и выразительностью."),
    Term("Подготовка вне льда", "Терминология тренеров", "Отработка доступных движений, координации и композиционных задач без скольжения на льду."),
    Term("Импровизация", "Терминология тренеров", "Создание движений в момент исполнения по музыкальному или образному заданию."),
    Term("Образ", "Терминология тренеров", "Художественная идея персонажа, настроения или истории, которую раскрывает программа."),
    Term("Интерпретация музыки", "Терминология тренеров", "Передача характера и структуры музыкального произведения через движение и композицию."),
    Term("Пластика", "Терминология тренеров", "Выразительное качество движений корпуса и конечностей, их непрерывность и согласованность."),
    Term("Координация", "Терминология тренеров", "Согласованная работа разных частей тела и управление движением в пространстве."),
    Term("Проприоцепция", "Терминология тренеров", "Ощущение положения и движения частей собственного тела без постоянного зрительного контроля."),
    Term("Кинестетическое ощущение", "Терминология тренеров", "Внутреннее ощущение движения, усилия и положения тела во время выполнения упражнения."),
    Term("Двигательный навык", "Терминология тренеров", "Освоенный способ выполнения движения, который становится более точным и устойчивым при практике."),
    Term("Закрепление навыка", "Терминология тренеров", "Этап практики, направленный на устойчивое и повторяемое выполнение уже освоенного движения."),
    Term("Перенос навыка", "Терминология тренеров", "Использование освоенного движения или качества в новом упражнении либо соревновательной ситуации."),
    Term("Тренировочная задача", "Терминология тренеров", "Конкретный результат, на который направлено упражнение или часть занятия."),
    Term("План-конспект занятия", "Терминология тренеров", "Запись целей, этапов, упражнений, времени и организационных указаний тренировки."),
    Term("Микроцикл", "Терминология тренеров", "Короткий повторяющийся отрезок тренировочного планирования, обычно включающий несколько занятий."),
    Term("Мезоцикл", "Терминология тренеров", "Средний по длительности блок подготовки с общей задачей и последовательностью микроциклов."),
    Term("Макроцикл", "Терминология тренеров", "Крупный период подготовки, охватывающий этапы тренировочного и соревновательного сезона."),
    Term("Подводящий период", "Терминология тренеров", "Этап подготовки перед стартом, когда работа направлена на готовность к соревнованию."),
    Term("Восстановление", "Терминология тренеров", "Процесс возвращения работоспособности после тренировочной нагрузки."),
    Term("Самоконтроль", "Терминология тренеров", "Наблюдение спортсмена за самочувствием, утомлением и качеством выполнения заданий с сообщением тренеру о проблемах."),
    Term("Этап начальной подготовки", "Спортивная подготовка", "Начальный этап многолетней спортивной подготовки, на котором осваивают базовые двигательные навыки, основы техники и правила безопасных занятий."),
    Term("Тренировочный этап", "Спортивная подготовка", "Этап спортивной специализации после начальной подготовки; содержание и нагрузка определяются утверждённой программой и возрастом спортсмена."),
    Term("Этап совершенствования спортивного мастерства", "Спортивная подготовка", "Этап многолетней подготовки, направленный на дальнейшее совершенствование техники, физической и соревновательной готовности."),
    Term("Этап высшего спортивного мастерства", "Спортивная подготовка", "Этап подготовки спортсменов высокого уровня с индивидуализированным планированием и комплексным контролем."),
    Term("Группа начальной подготовки", "Организация подготовки", "Учебно-тренировочная группа спортсменов, проходящих начальный этап подготовки."),
    Term("Тренировочная группа", "Организация подготовки", "Группа спортсменов, объединённых для занятий на тренировочном этапе спортивной подготовки."),
    Term("Индивидуальный план подготовки", "Планирование", "Документ с персональными задачами, объёмом работы, этапами и контрольными мероприятиями спортсмена."),
    Term("Годовой план", "Планирование", "План тренировочной работы на год с распределением задач, нагрузки, этапов и контрольных стартов."),
    Term("Рабочий план-график", "Планирование", "Календарное распределение тренировочных задач и часов по периодам и разделам подготовки."),
    Term("Календарный план спортивных мероприятий", "Планирование", "Перечень соревнований, контрольных мероприятий, сборов и других спортивных событий на определённый период."),
    Term("Журнал тренера группы", "Учёт тренировок", "Документ учёта состава группы, посещаемости, содержания занятий и выполненной тренировочной работы."),
    Term("Личная карточка спортсмена", "Учёт спортсменов", "Карточка с основными данными спортсмена, этапом подготовки, результатами контроля и спортивными достижениями."),
    Term("Контрольные нормативы", "Контроль подготовки", "Установленные показатели или тесты, по которым оценивают физическую и техническую подготовленность на соответствующем этапе."),
    Term("Контрольное тестирование", "Контроль подготовки", "Проведение тестов по установленной методике для оценки динамики подготовленности спортсмена."),
    Term("Комплексный педагогический контроль", "Контроль подготовки", "Систематический сбор и анализ данных о тренировочной работе и реакции спортсмена для корректировки плана."),
    Term("Оперативный контроль", "Контроль подготовки", "Наблюдение за состоянием и выполнением работы в ходе отдельного занятия или короткого периода."),
    Term("Этапный контроль", "Контроль подготовки", "Оценка изменений подготовленности по завершении определённого этапа тренировочного процесса."),
    Term("Медицинский контроль", "Контроль подготовки", "Медицинское наблюдение, необходимое для оценки допуска и состояния здоровья спортсмена."),
    Term("Врачебно-педагогическое наблюдение", "Контроль подготовки", "Совместная оценка реакции спортсмена на нагрузку медицинским специалистом и тренером."),
    Term("Подготовительный период", "Периодизация", "Часть годичного цикла, в которой формируют и развивают базу физической, технической и специальной подготовленности."),
    Term("Соревновательный период", "Периодизация", "Часть годичного цикла, в которой подготовка ориентирована на участие в соревнованиях и поддержание готовности."),
    Term("Переходный период", "Периодизация", "Период между основными циклами, предназначенный для восстановления и планового перехода к следующему этапу."),
    Term("Общеподготовительный этап", "Периодизация", "Часть подготовки с акцентом на общую физическую базу и освоение широкого круга двигательных навыков."),
    Term("Специально-подготовительный этап", "Периодизация", "Часть подготовки с акцентом на качества и упражнения, непосредственно связанные с требованиями фигурного катания."),
    Term("Техническая подготовка", "Виды подготовки", "Освоение и совершенствование техники скольжения, шагов, прыжков, вращений и других элементов."),
    Term("Тактическая подготовка", "Виды подготовки", "Подготовка к выбору и реализации решений в соревновательных условиях с учётом регламента и ситуации."),
    Term("Психологическая подготовка", "Виды подготовки", "Развитие навыков концентрации, саморегуляции и готовности выступать в тренировочных и соревновательных условиях."),
    Term("Интегральная подготовка", "Виды подготовки", "Объединение технической, физической, тактической и психологической готовности в целостное выполнение программы."),
    Term("Тренировочная нагрузка", "Планирование", "Воздействие тренировочной работы на организм; описывается, в частности, объёмом и интенсивностью."),
    Term("Распределение нагрузки", "Планирование", "Планирование объёма и интенсивности работы по занятиям, неделям, этапам и периодам."),
    Term("Объём тренировочной работы", "Планирование", "Количественная сторона выполненной работы: время, число повторений, элементов или упражнений."),
    Term("Интенсивность тренировочной работы", "Планирование", "Степень напряжённости выполняемой работы, определяемая характером, скоростью и сложностью заданий."),
    Term("Календарь контрольных нормативов", "Планирование", "Расписание дат проведения контрольных тестов и нормативов в течение тренировочного периода."),
    Term("Протокол соревнований", "Соревнования и учёт", "Официальная запись результатов участников соревнования и итоговых оценок."),
    Term("Спортивный разряд", "Соревнования и учёт", "Квалификационная ступень спортсмена, присваиваемая по действующим требованиям и подтверждённым результатам."),
    Term("Спортивная квалификация", "Соревнования и учёт", "Уровень спортивной подготовленности, подтверждаемый выполнением установленных требований."),
    Term("Тренировочное занятие", "Организация тренировок", "Организованная часть тренировочного процесса с целью, содержанием, дозировкой нагрузки и итогом."),
    Term("Подготовительная часть занятия", "Организация тренировок", "Начальная часть занятия, направленная на подготовку к основной работе."),
    Term("Основная часть занятия", "Организация тренировок", "Часть занятия, в которой решаются главные технические, физические или композиционные задачи."),
    Term("Заключительная часть занятия", "Организация тренировок", "Завершающая часть занятия с постепенным снижением нагрузки, подведением итогов и рекомендациями."),
    Term("План-конспект тренировки", "Планирование", "Подробная запись цели, задач, последовательности упражнений, времени и организационных указаний занятия."),
    Term("Учебно-тренировочный сбор", "Организация подготовки", "Организованный период совместной подготовки по утверждённому расписанию и программе."),
    Term("Спортивный резерв", "Спортивная подготовка", "Спортсмены, проходящие подготовку для дальнейшего спортивного совершенствования и возможного перехода на более высокий уровень."),
    Term("Модельные характеристики", "Контроль подготовки", "Ориентировочные показатели подготовленности, используемые для планирования и анализа; не заменяют индивидуальную оценку."),
    Term("Восстановительные мероприятия", "Восстановление", "Запланированные меры, помогающие восстановиться после нагрузки; подбираются с учётом возраста, состояния и рекомендаций специалистов."),
    Term("Самоконтроль спортсмена", "Контроль подготовки", "Наблюдение за самочувствием и субъективной реакцией на нагрузку с передачей значимой информации тренеру."),
    Term("Этап начальной подготовки (ЭНП)", "ФССП России 2025", "Первый этап спортивной подготовки по фигурному катанию. Его содержание и требования определяются действующим федеральным стандартом и программой спортивной организации."),
    Term("Учебно-тренировочный этап (УТЭ)", "ФССП России 2025", "Этап спортивной специализации, следующий за начальной подготовкой; включает планомерное освоение и совершенствование специальных навыков."),
    Term("Этап совершенствования спортивного мастерства (ССМ)", "ФССП России 2025", "Этап многолетней спортивной подготовки, ориентированный на дальнейшее совершенствование мастерства и соревновательную готовность."),
    Term("Этап высшего спортивного мастерства (ВСМ)", "ФССП России 2025", "Этап подготовки спортсменов высокого уровня по требованиям федерального стандарта."),
    Term("Одиночное катание", "Спортивные дисциплины России", "Спортивная дисциплина фигурного катания, в которой спортсмен выступает индивидуально; содержание соревнований определяется действующими правилами."),
    Term("Парное катание", "Спортивные дисциплины России", "Дисциплина фигурного катания, в которой пара выполняет совместную программу с парными элементами и синхронным взаимодействием."),
    Term("Танцы на льду", "Спортивные дисциплины России", "Дисциплина фигурного катания для пары, в которой основное внимание уделяется танцевальной технике, ритму, шагам и взаимодействию партнёров."),
    Term("Синхронное катание", "Спортивные дисциплины России", "Командная дисциплина, в которой группа фигуристов выполняет согласованные элементы и перестроения как единое целое."),
    Term("Контрольно-переводные нормативы", "ФССП России 2025", "Установленные испытания, используемые организацией для оценки выполнения требований и решения о переводе спортсмена на следующий этап подготовки."),
    Term("Норматив общей физической подготовки", "ФССП России 2025", "Контрольное упражнение или показатель, оценивающий общую физическую подготовленность в соответствии с приложениями федерального стандарта."),
    Term("Норматив специальной физической подготовки", "ФССП России 2025", "Контрольное упражнение или показатель, оценивающий физические качества, значимые для конкретной дисциплины фигурного катания."),
    Term("Объём соревновательной деятельности", "ФССП России 2025", "Учитываемое количество и виды соревнований, предусмотренные для этапа и дисциплины спортивной подготовки."),
    Term("Учебно-тренировочное мероприятие", "ФССП России 2025", "Организованное мероприятие спортивной подготовки, проводимое по утверждённому плану и направленное на решение тренировочных задач."),
    Term("Индивидуальный план спортивной подготовки", "ФССП России 2025", "Документ, определяющий персональные задачи и содержание подготовки спортсмена в случаях, предусмотренных федеральным стандартом."),
    Term("Годичный цикл спортивной подготовки", "ФССП России 2025", "Планируемый годовой период тренировочного процесса, включающий взаимосвязанные этапы и периоды подготовки."),
    Term("Инструкторская практика", "ФССП России 2025", "Практика освоения навыков организации и проведения отдельных упражнений или частей занятия под контролем специалиста."),
    Term("Судейская практика", "ФССП России 2025", "Освоение правил соревнований и практических навыков судейства в предусмотренных программой формах."),
    Term("Спортивный отбор", "ФССП России 2025", "Организованный процесс оценки соответствия спортсмена задачам и требованиям определённого этапа спортивной подготовки."),
    Term("Перевод на следующий этап подготовки", "ФССП России 2025", "Решение спортивной организации о продолжении подготовки на следующем этапе с учётом выполнения установленных требований и нормативов."),
    Term("Антидопинговое обеспечение", "ФССП России 2025", "Меры по профилактике нарушений антидопинговых правил и информированию спортсменов и персонала в рамках действующих требований."),
)

@Composable
private fun Glossary(c: Palette) {
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Все") }
    var selectedTerm by remember { mutableStateOf<Term?>(null) }
    var demoTerm by remember { mutableStateOf<Term?>(null) }
    val categories = listOf("Все") + glossary.map { it.category }.distinct()
    val result = glossary.filter { (category == "Все" || it.category == category) && (it.name.contains(query, true) || it.description.contains(query, true)) }

    // Один LazyColumn для всего экрана: заголовок, поиск, фильтры и карточки.
    // Это исключает вложенное измерение списка и появление пустой области над терминами.
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(start = 0.dp, end = 0.dp, top = 8.dp, bottom = 16.dp)
    ) {
        item {
            Text("Словарь фигурного катания", color = c.text, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Text("Нажми на термин, чтобы прочитать объяснение и посмотреть анимацию в 2D или 3D.", color = c.muted, fontSize = 11.sp)
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Найти термин") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                singleLine = true
            )
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                categories.forEach { itemCategory ->
                    FilterChip(
                        selected = category == itemCategory,
                        onClick = { category = itemCategory },
                        label = { Text(itemCategory, fontSize = 10.sp) }
                    )
                }
            }
        }
        items(result, key = { it.name }) { term ->
            Card(
                colors = CardDefaults.cardColors(containerColor = c.panel),
                modifier = Modifier.fillMaxWidth().clickable { selectedTerm = term }
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row {
                        Text(term.name, color = c.text, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text(term.category, color = c.accent, fontSize = 10.sp)
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(term.description, color = c.muted, fontSize = 13.sp)
                    Text("Подробнее  →", color = c.accent, fontSize = 11.sp, modifier = Modifier.padding(top = 7.dp))
                }
            }
        }
    }
    selectedTerm?.let { term ->
        val explanation = when (term.name) {
            "Дуга" -> "Дуга — базовый способ скольжения по непрерывной кривой. Фигурист едет на одной ноге, удерживая наружное или внутреннее ребро лезвия. Дуги выполняют вперёд и назад. Важны устойчивый корпус, мягкое колено и ровная траектория."
            "Тройка" -> "Тройка — поворот на одной ноге, после которого меняются направление скольжения и ребро. След на льду напоминает цифру 3. Качество зависит от чистого входа, контролируемого поворота и устойчивого выхода."
            "Моухок" -> "Моухок — переход с одной ноги на другую с сохранением общего направления движения. Фигурист меняет опорную ногу; существуют открытые и закрытые варианты."
            "Чоктау" -> "Чоктау — переход с одной ноги на другую, при котором меняются ребро и направление скольжения. Важны точная постановка конька и сохранение баланса."
            "Твиззлы" -> "Твиззлы — серия быстрых вращений на одной ноге с продвижением по льду. Фигурист сохраняет ось вращения и проходит несколько оборотов по траектории. Важны ритм и устойчивость."
            "Спираль" -> "Спираль — скольжение на одной ноге при поднятой свободной ноге. Положение ноги и корпуса может различаться. Это позиция на скольжении, а не вращение."
            "Шаговая дорожка" -> "Шаговая дорожка — последовательность шагов, поворотов и других движений, соединённых в непрерывную композицию. Она демонстрирует владение ребрами, разнообразие шагов и музыкальность."
            "Хореографическая дорожка" -> "Хореографическая дорожка объединяет выразительные движения, позиции, жесты и скольжение в последовательность, которая подчёркивает музыкальность и идею программы."
            "Выезд" -> "Выезд — движение после приземления прыжка. Фигурист сохраняет равновесие, контролирует ребро и продолжает скольжение без лишних шагов."
            else -> term.detail.ifBlank { term.description }
        }
        val searchTerm = "фигурное катание ${term.name} обучение"
        AlertDialog(
            onDismissRequest = { selectedTerm = null },
            title = { Text(term.name) },
            text = {
                Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                    Text(term.category.uppercase(), color = c.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(explanation, color = c.text, fontSize = 14.sp)
                    Spacer(Modifier.height(16.dp))
                    Text("Учебная схема показывает общий принцип движения.", color = c.muted, fontSize = 12.sp)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { demoTerm = term }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.PlayArrow, null)
                        Text("Показать как выполнить «${term.name}»")
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selectedTerm = null }) { Text("Закрыть") } }
        )
    }
    demoTerm?.let { term -> TechniqueDemoDialog(c, term, { demoTerm = null }) }
}

@Composable
private fun TechniqueDemoDialog(c: Palette, term: Term, close: () -> Unit) {
    var threeD by remember { mutableStateOf(false) }
    val frames = remember(term.name) { demoFormation(term.name) }
    var people by remember(term.name) { mutableStateOf(frames.first().people) }
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    fun playDemo() {
        job?.cancel()
        job = scope.launch {
            var index = 0
            while (true) {
                val from = frames[index % frames.size].people
                val to = frames[(index + 1) % frames.size].people
                for (n in 0..40) {
                    val t = n / 40f
                    people = from.map { a ->
                        val b = to.firstOrNull { it.id == a.id } ?: a
                        a.copy(x = a.x + (b.x - a.x) * t, y = a.y + (b.y - a.y) * t)
                    }
                    delay(35)
                }
                index = (index + 1) % frames.size
            }
        }
    }
    LaunchedEffect(term.name) { playDemo() }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().padding(12.dp), shape = RoundedCornerShape(22.dp), color = c.bg) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Как выполняется: ${term.name}", color = c.text, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = close) { Icon(Icons.Default.Close, "Закрыть", tint = c.text) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!threeD, { threeD = false }, label = { Text("2D") })
                    FilterChip(threeD, { threeD = true }, label = { Text("3D") })
                }
                Rink(c, people, frames, -1, threeD, {}, { _, _, _ -> }, Modifier.fillMaxWidth().height(360.dp))
                OutlinedButton(onClick = close, modifier = Modifier.fillMaxWidth()) { Text("Закрыть") }
            }
        }
    }
}

private fun demoFormation(term: String): List<Frame> {
    // Не подменяем неизвестную технику случайной траекторией; неподтверждённые термины остаются статичными.
    val groupTerms = setOf(
        "Линейный блок", "Поворотный блок", "Закрытый блок", "Открытый блок",
        "Линейная линия", "Поворотная линия", "Художественная линия", "Линия", "Блок",
        "Круг", "Вращающийся круг", "Перемещающийся круг", "Художественный круг",
        "Колесо", "Вращающееся колесо", "Перемещающееся колесо", "Художественное колесо",
        "Пересечение", "Пересечение под углом", "V-образное пересечение", "Пересечение типа Whip",
        "Пересечение с точкой пересечения", "Смешанный элемент", "Элемент перемещения",
        "Элемент без удержаний", "Парный элемент", "Групповой подъём", "Творческий элемент",
        "Творческий танцевальный элемент", "Художественный элемент", "Синхронное вращение",
        "Элемент твиззлов", "Групповой элемент", "Переход между формациями", "Зеркальное движение",
        "Подгруппа", "Выделяющийся фигурист (Highlighter)", "Полное командное движение",
        "Схема движения", "Змейка", "Диагональный проход", "Карусель", "Вертушка", "Мельница"
    )
    val count = if (term in groupTerms) 8 else 1
    val palette = listOf(0xFF42A5F5, 0xFFFFB74D, 0xFFAB86F5, 0xFF66CDAA)
    val base = (0 until count).map { i ->
        Person(i + 1, if (count > 1) "Команда ${i + 1}" else "Фигурист",
            .5f, .5f, palette[i % palette.size])
    }

    // Каждая группа терминов получает собственную геометрию траектории.
    // Для технических элементов одиночного катания показан след опорного фигуриста.
    val soloPath: List<Pair<Float, Float>> = when (term) {
        "Дуга", "Наружная дуга", "Внутренняя дуга", "Дуга вперёд", "Дуга назад" ->
            listOf(.16f to .72f, .34f to .48f, .58f to .35f, .82f to .48f)
        "Тройка", "Внутренняя тройка", "Наружная тройка" ->
            listOf(.18f to .72f, .43f to .52f, .50f to .35f, .68f to .50f, .82f to .72f)
        "Моухок", "Открытый моухок", "Закрытый моухок" ->
            listOf(.18f to .50f, .40f to .50f, .52f to .34f, .64f to .50f, .84f to .50f)
        "Чоктау", "Открытый чоктау", "Закрытый чоктау" ->
            listOf(.18f to .72f, .40f to .56f, .52f to .40f, .66f to .56f, .84f to .72f)
        "Твиззлы", "Твиззл", "Серия твиззлов" ->
            listOf(.18f to .50f, .36f to .38f, .54f to .50f, .72f to .62f, .86f to .50f)
        "Спираль", "Ласточка", "Гидроблейд" ->
            listOf(.14f to .62f, .36f to .56f, .60f to .42f, .86f to .36f)
        "Шаговая дорожка", "Хореографическая дорожка" ->
            listOf(.14f to .72f, .32f to .34f, .50f to .68f, .68f to .30f, .86f to .62f)
        "Выезд", "Выход из прыжка" ->
            listOf(.50f to .50f, .58f to .46f, .70f to .42f, .86f to .38f)
        "Перетяжка", "Смена ребра" ->
            listOf(.16f to .38f, .36f to .58f, .58f to .38f, .84f to .58f)
        "Вращение", "Винт", "Заклон", "Бильман", "Волчок" ->
            listOf(.50f to .50f, .60f to .40f, .50f to .30f, .40f to .40f, .50f to .50f)
        "Прыжок", "Прыжковый элемент", "Ойлер", "Перекидной", "Сальхов", "Тулуп", "Риттбергер", "Флип", "Лутц", "Аксель" ->
            listOf(.18f to .62f, .34f to .52f, .50f to .30f, .66f to .52f, .84f to .62f)
        else -> listOf(.5f to .5f)
    }

    return (0..3).map { phase ->
        val positions = if (count == 1) {
            val point = soloPath[phase.coerceAtMost(soloPath.lastIndex)]
            listOf(base[0].copy(x = point.first, y = point.second))
        } else {
            base.mapIndexed { i, person ->
                val t = phase / 3.0
                val angle = 2.0 * Math.PI * i / count
                val x: Double
                val y: Double
                when (term) {
                    "Линия", "Линейная линия", "Поворотная линия", "Художественная линия" -> {
                        x = .14 + i * .103 + t * .10
                        y = .50 + .045 * kotlin.math.sin(angle + t * Math.PI * 2)
                    }
                    "Блок", "Линейный блок", "Поворотный блок", "Закрытый блок", "Открытый блок" -> {
                        x = .29 + (i % 4) * .14 + t * .04
                        y = .36 + (i / 4) * .28 + .035 * kotlin.math.sin(t * Math.PI * 2 + i)
                    }
                    "Пересечение", "Пересечение под углом", "V-образное пересечение",
                    "Пересечение типа Whip", "Пересечение с точкой пересечения" -> {
                        val side = if (i % 2 == 0) -1.0 else 1.0
                        x = .5 + side * (.30 - .22 * t)
                        y = .18 + (i / 2) * .20 + (if (i % 2 == 0) t else -t) * .10
                    }
                    "Колесо", "Вращающееся колесо", "Перемещающееся колесо", "Художественное колесо",
                    "Вертушка", "Мельница" -> {
                        val a = angle + t * Math.PI * 1.5
                        val radius = if (term == "Мельница") .10 + (i % 2) * .08 else .20
                        x = .5 + radius * kotlin.math.cos(a)
                        y = .5 + radius * kotlin.math.sin(a)
                    }
                    "Змейка" -> {
                        x = .12 + t * .76
                        y = .5 + .24 * kotlin.math.sin(t * Math.PI * 2 + i * .42)
                    }
                    "Диагональный проход" -> {
                        x = .12 + t * .76
                        y = .18 + (i * .085) + t * .48
                    }
                    "Круг", "Вращающийся круг", "Перемещающийся круг", "Художественный круг",
                    "Карусель", "Синхронное вращение" -> {
                        val a = angle + t * Math.PI * 2
                        x = .5 + .23 * kotlin.math.cos(a)
                        y = .5 + .23 * kotlin.math.sin(a)
                    }
                    else -> {
                        val a = angle + t * Math.PI
                        x = .5 + .20 * kotlin.math.cos(a)
                        y = .5 + .20 * kotlin.math.sin(a)
                    }
                }
                person.copy(x = x.toFloat().coerceIn(.08f, .92f), y = y.toFloat().coerceIn(.08f, .92f))
            }
        }
        Frame("Фаза ${phase + 1}", positions, term, 1400)
    }
}

@Composable
private fun Settings(c: Palette, skin: Skin, discipline: String, type: String, setSkin: (Skin) -> Unit, setDiscipline: (String) -> Unit, setType: (String) -> Unit, save: () -> Unit, load: () -> Unit, export: () -> Unit, import: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(top = 12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Настройки программы", color = c.text, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        SettingCard(c, "Оформление") {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(Skin.DARK to "Тёмная", Skin.LIGHT to "Светлая", Skin.NEON to "Неон").forEach { (s, label) -> FilterChip(skin == s, { setSkin(s) }, label = { Text(label, fontSize = 10.sp) }) }
            }
        }
        SettingCard(c, "Дисциплина") {
            listOf("Одиночное катание", "Парное катание", "Танцы на льду", "Синхронное катание").forEach { value ->
                Row(Modifier.fillMaxWidth().clickable { setDiscipline(value) }, verticalAlignment = Alignment.CenterVertically) { RadioButton(discipline == value, { setDiscipline(value) }); Text(value, color = c.text, fontSize = 13.sp) }
            }
        }
        SettingCard(c, "Тип программы") {
            listOf("Короткая программа", "Произвольная программа", "Показательный номер", "Тренировочная композиция").forEach { value ->
                Row(Modifier.fillMaxWidth().clickable { setType(value) }, verticalAlignment = Alignment.CenterVertically) { RadioButton(type == value, { setType(value) }); Text(value, color = c.text, fontSize = 13.sp) }
            }
        }
        SettingCard(c, "Данные проекта") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = save, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Save, null); Text("Сохранить") }
                    OutlinedButton(onClick = load, modifier = Modifier.weight(1f)) { Icon(Icons.Default.FolderOpen, null); Text("Загрузить") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = export, modifier = Modifier.weight(1f)) { Icon(Icons.Default.FileUpload, null); Text("Экспорт JSON") }
                    OutlinedButton(onClick = import, modifier = Modifier.weight(1f)) { Icon(Icons.Default.FileDownload, null); Text("Импорт JSON") }
                }
                Text("Экспорт создаёт файл проекта, который можно перенести на другое устройство или сохранить отдельно.", color = c.muted, fontSize = 10.sp)
            }
        }
        Text("3D-сцена и проверка траекторий предназначены для предварительного планирования. Перед использованием программы на льду проверьте построения и безопасность с тренером.", color = c.muted, fontSize = 11.sp)
    }
}


@Composable
private fun TrainerCabinet(c: Palette) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("coach_cabinet", Context.MODE_PRIVATE) }
    val athletes = remember { mutableStateListOf<String>() }
    val sessions = remember { mutableStateListOf<String>() }
    val diary = remember { mutableStateListOf<String>() }
    var section by remember { mutableStateOf("Спортсмены") }
    var name by remember { mutableStateOf("") }
    var group by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf("") }
    var date by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        fun read(key: String, target: MutableList<String>) {
            try { val a = JSONArray(prefs.getString(key, "[]") ?: "[]"); for (i in 0 until a.length()) target.add(a.optString(i)) } catch (_: Exception) {}
        }
        read("athletes", athletes); read("sessions", sessions); read("diary", diary)
    }
    fun persist() {
        fun array(items: List<String>) = JSONArray().apply { items.forEach { put(it) } }.toString()
        prefs.edit().putString("athletes", array(athletes)).putString("sessions", array(sessions)).putString("diary", array(diary)).apply()
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Кабинет тренера", color = c.text, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        Text("Локальный журнал: записи хранятся на этом устройстве.", color = c.muted, fontSize = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf("Спортсмены", "Расписание", "Дневник").forEach { s ->
                FilterChip(selected = section == s, onClick = { section = s }, label = { Text(s, fontSize = 11.sp) })
            }
        }
        SettingCard(c, when(section) { "Спортсмены" -> "Карточка спортсмена"; "Расписание" -> "Новое занятие"; else -> "Запись тренировки" }) {
            OutlinedTextField(name, { name = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(when(section) { "Спортсмены" -> "Имя спортсмена"; "Расписание" -> "Название занятия"; else -> "Тема тренировки" }) })
            if (section != "Дневник") OutlinedTextField(group, { group = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(if (section == "Спортсмены") "Группа / дисциплина" else "Группа") })
            OutlinedTextField(date, { date = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(if (section == "Расписание") "Дата и время" else "Дата (необязательно)") })
            OutlinedTextField(detail, { detail = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text(if (section == "Спортсмены") "Цели и рабочие заметки" else "Задачи и заметки") })
            Button(onClick = {
                if (name.isNotBlank()) {
                    val line = listOf(name.trim(), group.trim(), date.trim(), detail.trim()).filter { it.isNotBlank() }.joinToString(" · ")
                    when(section) { "Спортсмены" -> athletes.add(line); "Расписание" -> sessions.add(line); else -> diary.add(line) }
                    persist(); name = ""; group = ""; date = ""; detail = ""
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("Сохранить запись") }
        }
        val items = when(section) { "Спортсмены" -> athletes; "Расписание" -> sessions; else -> diary }
        SettingCard(c, when(section) { "Спортсмены" -> "Спортсмены (${athletes.size})"; "Расписание" -> "Занятия (${sessions.size})"; else -> "Записи дневника (${diary.size})" }) {
            if (items.isEmpty()) Text("Пока нет записей.", color = c.muted, fontSize = 12.sp)
            items.toList().forEachIndexed { index, item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(item, color = c.text, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { items.removeAt(index); persist() }) { Text("Удалить", color = c.muted) }
                }
                Divider(color = c.muted.copy(alpha = 0.25f))
            }
        }
        Text("Для расширенного планирования, отметок посещаемости, планов, соревнований, видеоразборов и учёта оплат откройте веб-кабинет тренера из веб-студии. Не сохраняйте здесь медицинские и другие чувствительные сведения.", color = c.muted, fontSize = 11.sp)
    }
}

@Composable
private fun SettingCard(c: Palette, title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = c.panel), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(13.dp)) { Text(title, color = c.text, fontWeight = FontWeight.SemiBold); Spacer(Modifier.height(7.dp)); content() }
    }
}
