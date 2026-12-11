package ru.icechoreo.icechoreostudio

import android.os.Bundle
import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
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

private enum class Tab(val title: String) { EDITOR("Площадка"), STEPS("Шаги"), WORDS("Словарь"), SETTINGS("Настройки") }
private enum class Skin { DARK, LIGHT, NEON }
private data class Person(val id: Int, val name: String, val x: Float, val y: Float, val color: Long, val direction: String = "Вперёд")
private data class Frame(val title: String, val people: List<Person>, val element: String = "Переход", val durationMs: Int = 2000, val note: String = "")
private data class Term(val name: String, val category: String, val description: String)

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
    fun save() {
        try {
            val root = JSONObject().put("name", programName).put("discipline", discipline).put("type", programType).put("bpm", bpm)
            root.put("frames", JSONArray().apply {
                frames.forEach { f ->
                    put(JSONObject().put("title", f.title).put("element", f.element).put("durationMs", f.durationMs).put("note", f.note).put("people", JSONArray().apply {
                        f.people.forEach { s ->
                            put(JSONObject().put("id", s.id).put("name", s.name).put("x", s.x).put("y", s.y)
                                .put("color", s.color).put("direction", s.direction))
                        }
                    }))
                }
            })
            context.getSharedPreferences("choreo", Context.MODE_PRIVATE).edit().putString("data", root.toString()).apply()
            message = "Программа сохранена"
        } catch (_: Exception) { message = "Ошибка сохранения" }
    }
    fun load() {
        try {
            val root = JSONObject(context.getSharedPreferences("choreo", Context.MODE_PRIVATE).getString("data", null) ?: error("empty"))
            programName = root.optString("name", "Моя программа")
            discipline = root.optString("discipline", discipline)
            programType = root.optString("type", programType)
            bpm = root.optInt("bpm", bpm).coerceIn(30, 300)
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
                val raw = context.getSharedPreferences("choreo", Context.MODE_PRIVATE).getString("data", null)
                    ?: error("Сначала сохрани программу")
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
                            icon = { Icon(when (t) { Tab.EDITOR -> Icons.Default.GridOn; Tab.STEPS -> Icons.Default.Timeline; Tab.WORDS -> Icons.Default.MenuBook; Tab.SETTINGS -> Icons.Default.Tune }, t.title) },
                            label = { Text(t.title, fontSize = 10.sp) })
                    }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 15.dp)) {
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
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Ледовая площадка", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold); Text("Перетаскивай фигуристов пальцем", color = c.muted, fontSize = 11.sp) }
            FilterChip(threeD, toggle3d, label = { Text(if (threeD) "3D" else "2D") }, leadingIcon = { Icon(Icons.Default.ViewInAr, null) })
            IconButton(onClick = rename) { Icon(Icons.Default.Edit, "Переименовать", tint = c.text) }
        }
        Rink(c, people, frames, selected, threeD, select, move, Modifier.fillMaxWidth().weight(1f))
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
    Canvas(modifier.clip(RoundedCornerShape(20.dp)).background(c.ice).border(1.dp, c.accent.copy(alpha = .4f), RoundedCornerShape(20.dp))
        .pointerInput(people, selected) {
            var active = selected
            detectDragGestures(onDragStart = { point ->
                active = people.minByOrNull { hypot((it.x * size.width - point.x).toDouble(), (it.y * size.height - point.y).toDouble()) }?.id ?: -1
                if (active > 0) select(active)
            }, onDrag = { change, _ ->
                change.consume()
                if (active > 0) move(active, change.position.x / size.width, change.position.y / size.height)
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
        if (threeD) {
            drawLine(line, Offset(w * .08f, h * .18f), Offset(w * .92f, h * .08f), 2f)
            drawLine(line, Offset(w * .08f, h * .82f), Offset(w * .92f, h * .92f), 2f)
        }
        val ids = frames.flatMap { it.people }.map { it.id }.distinct()
        ids.forEach { id ->
            val route = frames.mapNotNull { frame -> frame.people.firstOrNull { it.id == id } }
            for (i in 0 until route.lastIndex) {
                val a = route[i]; val b = route[i + 1]
                val ax = if (threeD) w * (.12f + a.x * .76f) else w * a.x
                val ay = if (threeD) h * (.10f + a.y * .80f) else h * a.y
                val bx = if (threeD) w * (.12f + b.x * .76f) else w * b.x
                val by = if (threeD) h * (.10f + b.y * .80f) else h * b.y
                drawLine(Color(a.color).copy(alpha = .38f), Offset(ax, ay), Offset(bx, by), 4f, cap = StrokeCap.Round)
            }
        }
        people.forEach { s ->
            val x = if (threeD) w * (.12f + s.x * .76f) else w * s.x
            val y = if (threeD) h * (.10f + s.y * .80f) else h * s.y
            val scale = if (threeD) (.72f + s.y * .42f) else 1f
            val radius = (if (s.id == selected) 23f else 19f) * scale
            drawOval(Color(0x55000000), Offset(x - 20f * scale, y + 16f * scale), androidx.compose.ui.geometry.Size(40f * scale, 12f * scale))
            drawCircle(Color(s.color).copy(alpha = .22f), radius * 1.45f, Offset(x, y))
            drawCircle(Color(s.color), radius, Offset(x, y))
            drawCircle(Color.White.copy(alpha = .9f), radius, Offset(x, y), style = Stroke(if (s.id == selected) 3f else 1.5f))
            drawCircle(Color(0xFFFFE0BD), 5.5f * scale, Offset(x, y - 9f * scale))
            drawLine(Color.White, Offset(x, y - 3f * scale), Offset(x, y + 10f * scale), 3f * scale, cap = StrokeCap.Round)
            drawLine(Color.White, Offset(x - 10f * scale, y + 1f * scale), Offset(x + 10f * scale, y - 4f * scale), 2.5f * scale, cap = StrokeCap.Round)
            drawLine(Color.White, Offset(x, y + 9f * scale), Offset(x - 8f * scale, y + 19f * scale), 2.5f * scale, cap = StrokeCap.Round)
            drawLine(Color.White, Offset(x, y + 9f * scale), Offset(x + 8f * scale, y + 19f * scale), 2.5f * scale, cap = StrokeCap.Round)
            drawContext.canvas.nativeCanvas.drawText(s.name.take(14), x, y + 38f,
                android.graphics.Paint().apply { color = android.graphics.Color.DKGRAY; textSize = 25f; textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true })
        }
    }
}


private class AudioController(private val context: Context) {
    var player by mutableStateOf<MediaPlayer?>(null)
        private set
    var audioName by mutableStateOf("Музыка не выбрана")
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var duration by mutableIntStateOf(0)
        private set
    var position by mutableIntStateOf(0)
        private set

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
    Term("Перетяжка", "Скольжение", "Переход с одного ребра на другое без смены ноги.")
)

@Composable
private fun Glossary(c: Palette) {
    var query by remember { mutableStateOf("") }; var category by remember { mutableStateOf("Все") }
    val categories = listOf("Все") + glossary.map { it.category }.distinct()
    val result = glossary.filter { (category == "Все" || it.category == category) && (it.name.contains(query, true) || it.description.contains(query, true)) }
    Column(Modifier.fillMaxSize().padding(top = 12.dp)) {
        Text("Словарь фигурного катания", color = c.text, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Найти термин") }, leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { categories.forEach { FilterChip(category == it, { category = it }, label = { Text(it, fontSize = 10.sp) }) } }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(result) { term ->
                Card(colors = CardDefaults.cardColors(containerColor = c.panel), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Row { Text(term.name, color = c.text, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)); Text(term.category, color = c.accent, fontSize = 10.sp) }
                        Spacer(Modifier.height(5.dp)); Text(term.description, color = c.muted, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun Settings(c: Palette, skin: Skin, discipline: String, type: String, setSkin: (Skin) -> Unit, setDiscipline: (String) -> Unit, setType: (String) -> Unit, save: () -> Unit, load: () -> Unit, export: () -> Unit, import: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
        Text("Версия 1.0.0 • Проверка траекторий и 3D-визуализация будут расширяться в следующих версиях. Текущая схема предназначена для предварительного планирования.", color = c.muted, fontSize = 11.sp)
    }
}

@Composable
private fun SettingCard(c: Palette, title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = c.panel), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(13.dp)) { Text(title, color = c.text, fontWeight = FontWeight.SemiBold); Spacer(Modifier.height(7.dp)); content() }
    }
}
