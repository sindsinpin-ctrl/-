package com.example.sciencefeed

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Article(val id: Long, val title: String, val text: String, val image: String?, val topic: String)
data class Cat(val emoji: String, val color: Color, val queries: List<String>)

val CATS = linkedMapOf(
    "Философия" to Cat("🏛️", Color(0xFF7E57C2), listOf("философия", "этика философия", "стоицизм", "экзистенциализм")),
    "Математика" to Cat("📐", Color(0xFF1E88E5), listOf("математика", "теория чисел", "математическая логика", "теория вероятностей")),
    "Эмоции" to Cat("💛", Color(0xFFF59E0B), listOf("эмоции", "психология эмоции", "когнитивные искажения", "эмоциональный интеллект")),
    "Физика" to Cat("⚛️", Color(0xFF00897B), listOf("физика", "квантовая механика", "теория относительности", "термодинамика")),
    "Биология" to Cat("🧬", Color(0xFF43A047), listOf("биология", "эволюция", "генетика", "микробиология")),
    "Медицина" to Cat("🩺", Color(0xFFE53935), listOf("медицина", "физиология человека", "иммунология", "фармакология")),
    "Космос" to Cat("🪐", Color(0xFF3949AB), listOf("астрономия", "космос", "экзопланеты", "чёрные дыры")),
    "Экономика" to Cat("📈", Color(0xFF6D4C41), listOf("экономика", "поведенческая экономика", "финансы")),
    "Мозг" to Cat("🧠", Color(0xFFD81B60), listOf("нейронаука", "память психология", "сон мозг", "когнитивная психология")),
    "Химия" to Cat("🧪", Color(0xFF8E24AA), listOf("химия", "органическая химия", "химические элементы")),
    "История науки" to Cat("📜", Color(0xFF546E7A), listOf("история науки", "великие учёные", "научные открытия")),
    "Языки" to Cat("🗣️", Color(0xFFEF6C00), listOf("лингвистика", "языки мира", "этимология"))
)

suspend fun fetchPage(query: String, offset: Int): List<Article> = withContext(Dispatchers.IO) {
    val url = "https://ru.wikipedia.org/w/api.php?action=query&format=json&generator=search" +
        "&gsrsearch=${URLEncoder.encode(query, "UTF-8")}&gsrlimit=10&gsroffset=$offset" +
        "&prop=extracts%7Cpageimages&exintro=1&explaintext=1&exsentences=4" +
        "&piprop=thumbnail&pithumbsize=700"
    val c = URL(url).openConnection() as HttpURLConnection
    c.setRequestProperty("User-Agent", "ScienceFeed/1.0 (Android learning app)")
    c.connectTimeout = 10000
    c.readTimeout = 10000
    val body = c.inputStream.bufferedReader().use { it.readText() }
    val pages = JSONObject(body).optJSONObject("query")?.optJSONObject("pages")
        ?: return@withContext emptyList()
    pages.keys().asSequence().map { pages.getJSONObject(it) }
        .sortedBy { it.optInt("index") }
        .mapNotNull { p ->
            val t = p.optString("extract").trim()
            if (t.length < 80) null
            else Article(p.getLong("pageid"), p.getString("title"), t,
                p.optJSONObject("thumbnail")?.optString("source"), query)
        }.toList()
}

fun loadSaved(p: SharedPreferences): List<Article> =
    (p.getStringSet("saved", emptySet()) ?: emptySet()).mapNotNull {
        runCatching {
            val o = JSONObject(it)
            Article(o.getLong("id"), o.getString("t"), o.getString("x"),
                o.optString("i").ifEmpty { null }, o.optString("c"))
        }.getOrNull()
    }

fun storeSaved(p: SharedPreferences, l: List<Article>) {
    p.edit().putStringSet("saved", l.map {
        JSONObject().put("id", it.id).put("t", it.title).put("x", it.text)
            .put("i", it.image ?: "").put("c", it.topic).toString()
    }.toSet()).apply()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { App() } }
    }
}

@Composable
fun Badge(cat: String) {
    val c = CATS[cat]
    Surface(color = c?.color ?: Color.Gray, shape = RoundedCornerShape(50)) {
        Text("${c?.emoji ?: "📚"} $cat", color = Color.White, fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("sf", Context.MODE_PRIVATE) }
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var topic by remember { mutableStateOf("Всё") }
    var onlySaved by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(loadSaved(prefs)) }
    val items = remember { mutableStateListOf<Article>() }
    val offsets = remember { mutableMapOf<String, Int>() }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    fun load(reset: Boolean) {
        if (loading && !reset) return
        scope.launch {
            loading = true
            error = null
            try {
                if (reset) { items.clear(); offsets.clear() }
                val cat = if (topic == "Всё") CATS.keys.random() else topic
                val q = CATS[cat]!!.queries.random()
                val off = offsets[q] ?: 0
                val page = fetchPage(q, off)
                offsets[q] = off + 10
                val have = items.map { it.id }.toSet()
                items.addAll(page.filter { it.id !in have }.map { it.copy(topic = cat) })
            } catch (e: Exception) {
                error = "Нет соединения. Нажмите «Обновить»."
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(topic) { load(true) }
    LaunchedEffect(listState, onlySaved) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last -> if (!onlySaved && items.isNotEmpty() && last >= items.size - 3) load(false) }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("🔬 Наука в ленте", fontWeight = FontWeight.Bold) },
            actions = { TextButton(onClick = { load(true) }) { Text("Обновить") } }
        )
    }) { pad ->
        Column(Modifier.padding(pad)) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = onlySaved, onClick = { onlySaved = !onlySaved },
                    label = { Text("★ Избранное") })
                (listOf("Всё") + CATS.keys).forEach { t ->
                    FilterChip(selected = !onlySaved && t == topic,
                        onClick = { onlySaved = false; topic = t },
                        label = { Text(if (t == "Всё") "✨ Всё" else "${CATS[t]!!.emoji} $t") })
                }
            }
            val shown = if (onlySaved) saved else items.toList()
            LazyColumn(state = listState, contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(shown, key = { it.id }) { a ->
                    val isSaved = saved.any { it.id == a.id }
                    val cat = CATS[a.topic]
                    val col = cat?.color ?: Color.Gray
                    ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                        Box(Modifier.fillMaxWidth().height(190.dp)) {
                            Box(Modifier.fillMaxSize()
                                .background(Brush.linearGradient(listOf(col, col.copy(alpha = 0.55f)))),
                                contentAlignment = Alignment.Center) {
                                Text(cat?.emoji ?: "📚", fontSize = 56.sp)
                            }
                            if (a.image != null) AsyncImage(
                                model = a.image, contentDescription = a.title,
                                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            Box(Modifier.padding(12.dp)) { Badge(a.topic) }
                        }
                        Column(Modifier.padding(16.dp)) {
                            Text(a.title, style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(8.dp))
                            Text(a.text, style = MaterialTheme.typography.bodyMedium)
                            Row {
                                TextButton(onClick = {
                                    saved = if (isSaved) saved.filter { it.id != a.id } else saved + a
                                    storeSaved(prefs, saved)
                                }) { Text(if (isSaved) "★ В избранном" else "☆ Сохранить") }
                                TextButton(onClick = {
                                    uri.openUri("https://ru.wikipedia.org/?curid=${a.id}")
                                }) { Text("Читать полностью") }
                            }
                        }
                    }
                }
                item {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        if (loading && !onlySaved) CircularProgressIndicator()
                        else if (error != null && !onlySaved) Text(error!!)
                        else if (onlySaved && saved.isEmpty()) Text("Пока ничего не сохранено")
                    }
                }
            }
        }
    }
}
