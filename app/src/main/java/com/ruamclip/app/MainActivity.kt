@file:OptIn(ExperimentalMaterial3Api::class)

package com.ruamclip.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.MotionEvent
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import androidx.compose.material3.Checkbox
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

// ---------- สี ----------
val Accent = Color(0xFFC93D12)
val Ink = Color(0xFF1B1B1F)
val Muted = Color(0xFF5F6168)
val Bg = Color(0xFFF6F5F2)
val Line = Color(0xFFE7E4DE)
val Good = Color(0xFF1F7A4A)
val Info = Color(0xFF2457C5)
val ThumbBg = Color(0xFFE4E1DA)

/** รายการคลิปที่เลือกไว้ แต่ยังไม่กดเริ่มรวม */
object Draft {
    val uris = mutableStateListOf<Uri>()
    val hints = mutableStateMapOf<Int, String>()
    val links = mutableStateMapOf<Int, String>()
    var jump by mutableIntStateOf(0) // เพิ่มค่าเพื่อสั่งให้กลับไปหน้าเลือกคลิป (ตอนรับคลิปที่แชร์มา)
    fun clear() {
        uris.clear(); hints.clear(); links.clear()
        sharedDir().listFiles()?.forEach { it.delete() }
    }
    fun sharedDir() = File(Repo.root, "shared").apply { mkdirs() }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Repo.init(this)
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Accent, onPrimary = Color.White,
                    background = Bg, surface = Color.White, onSurface = Ink,
                    surfaceVariant = Color(0xFFECEAE5), secondaryContainer = Color(0xFFFDE3D8),
                )
            ) { AppRoot() }
        }
        handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    /** รับคลิปที่แชร์มาจากแอปอื่น (เช่น Grok / Meta AI) โดยไม่ต้องเซฟลงแกลเลอรี */
    @Suppress("DEPRECATION")
    private fun handleShare(intent: Intent?) {
        if (intent == null) return
        if (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE) return
        // บางแอปส่งไฟล์มาใน EXTRA_STREAM บางแอปส่งใน clipData จึงอ่านทุกที่
        val found = LinkedHashSet<Uri>()
        (intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)?.let { found += it }
        try {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { found += it }
        } catch (_: Exception) {
        }
        intent.clipData?.let { cd -> for (i in 0 until cd.itemCount) cd.getItemAt(i).uri?.let { found += it } }
        intent.data?.let { found += it }
        val uris = found.toList()
        if (uris.isEmpty()) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (text != null && text.contains("http")) {
                Toast.makeText(
                    this, "ได้รับเป็นลิงก์ ไม่ใช่ไฟล์วิดีโอ\nในแอป AI ให้เลือกแชร์ \"วิดีโอ\" แทน \"คัดลอกลิงก์\"",
                    Toast.LENGTH_LONG
                ).show()
            }
            return
        }
        intent.action = null // กันรับซ้ำตอนหมุนจอ
        lifecycleScope.launch {
            val copied = withContext(Dispatchers.IO) {
                uris.mapNotNull { u ->
                    try {
                        val f = File(Draft.sharedDir(), "${UUID.randomUUID()}.mp4")
                        contentResolver.openInputStream(u)!!.use { input -> f.outputStream().use { input.copyTo(it) } }
                        Uri.fromFile(f)
                    } catch (_: Exception) {
                        null
                    }
                }
            }
            Draft.uris.addAll(copied)
            Draft.jump++
            Toast.makeText(this@MainActivity, "รับคลิปมา ${copied.size} ไฟล์", Toast.LENGTH_SHORT).show()
        }
    }
}

enum class Tab { PICK, QUEUE, RESULTS }

@Composable
fun AppRoot() {
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf(Tab.PICK) }
    var detailId by remember { mutableStateOf<String?>(null) }
    var showSettings by remember { mutableStateOf(false) }

    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        // ถ้ามีงานค้างตอนเปิดแอป ให้ทำต่อ
        if (Repo.jobs.value.any { it.status in Status.ACTIVE }) MergeWorker.enqueue(ctx)
    }

    LaunchedEffect(Draft.jump) {
        if (Draft.jump > 0) { tab = Tab.PICK; detailId = null; showSettings = false }
    }

    BackHandler(enabled = detailId != null || showSettings) {
        if (showSettings) showSettings = false else detailId = null
    }

    val title = when {
        showSettings -> "ตั้งค่า"
        detailId != null -> Repo.get(detailId!!)?.title ?: "คลิป"
        tab == Tab.PICK -> "รวมคลิป"
        tab == Tab.QUEUE -> "กำลังรวม"
        else -> "พร้อมโพสต์"
    }

    Scaffold(
        containerColor = Bg,
        topBar = {
            TopAppBar(
                title = { Text(title, fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg),
                navigationIcon = {
                    if (detailId != null || showSettings) {
                        IconButton(onClick = { if (showSettings) showSettings = false else detailId = null }) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "กลับ")
                        }
                    }
                },
                actions = {
                    if (!showSettings) IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "ตั้งค่า")
                    }
                },
            )
        },
        bottomBar = {
            if (detailId == null && !showSettings) {
                val jobs by Repo.jobs.collectAsState()
                val active = jobs.count { it.status in Status.ACTIVE }
                val ready = jobs.count { it.status == Status.DONE && !it.posted }
                NavigationBar(containerColor = Color.White) {
                    NavigationBarItem(tab == Tab.PICK, { tab = Tab.PICK },
                        { Icon(Icons.Default.Add, null) }, label = { Text("เลือกคลิป") })
                    NavigationBarItem(tab == Tab.QUEUE, { tab = Tab.QUEUE },
                        { Icon(Icons.Default.Refresh, null) },
                        label = { Text(if (active > 0) "กำลังรวม ($active)" else "กำลังรวม") })
                    NavigationBarItem(tab == Tab.RESULTS, { tab = Tab.RESULTS },
                        { Icon(Icons.Default.Check, null) },
                        label = { Text(if (ready > 0) "พร้อมโพสต์ ($ready)" else "พร้อมโพสต์") })
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                showSettings -> SettingsScreen()
                detailId != null -> DetailScreen(detailId!!, onDeleted = { detailId = null })
                tab == Tab.PICK -> PickScreen(onStarted = { tab = Tab.QUEUE })
                tab == Tab.QUEUE -> QueueScreen(onOpenResults = { tab = Tab.RESULTS })
                else -> ResultsScreen(onOpen = { detailId = it })
            }
        }
    }
}

// ---------- ภาพตัวอย่าง ----------
@Composable
fun Thumb(src: String?, modifier: Modifier, label: String? = null, onClick: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, src) {
        value = if (src == null) null else withContext(Dispatchers.IO) { Thumbs.load(ctx, src) }
    }
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(ThumbBg)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        bmp?.let {
            Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        if (label != null) {
            Text(
                label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                    .background(Color(0x99000000), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp)
            )
        }
    }
}

@Composable
fun WhiteCard(content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth(),
    ) { Box(Modifier.padding(14.dp)) { content() } }
}

// ---------- 1. เลือกคลิป ----------
@Composable
fun PickScreen(onStarted: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var perClip by remember { mutableIntStateOf(Prefs.scenesPerClip(ctx)) }
    var copying by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(60)) { list ->
        Draft.uris.addAll(list)
    }
    fun pick() = picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))

    val groups = Draft.uris.chunked(perClip)

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("ซีนต่อ 1 คลิป", color = Muted, fontSize = 14.sp)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                (2..10).forEach { n ->
                    FilterChip(
                        selected = perClip == n,
                        onClick = { perClip = n; Prefs.set(ctx, "scenes", n); Draft.hints.clear(); Draft.links.clear() },
                        label = { Text("$n") },
                        modifier = Modifier.padding(end = 6.dp),
                    )
                }
            }
            if (Draft.uris.isNotEmpty()) {
                val leftover = Draft.uris.size % perClip
                Text(
                    "เลือกมา ${Draft.uris.size} ไฟล์ → ได้ ${groups.size} คลิป · เรียงตามลำดับที่กดเลือก" +
                        if (leftover != 0) "\nคลิปสุดท้ายมีแค่ $leftover ซีน" else "",
                    color = Muted, fontSize = 13.sp,
                )
            }
        }

        if (Draft.uris.isEmpty()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(32.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("เลือกคลิปจากแกลเลอรีทีเดียวได้หลายไฟล์", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("กดเลือกเรียงตามลำดับ ซีน 1 → ซีน 2 ของแต่ละคลิป", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { pick() }, modifier = Modifier.height(48.dp)) { Text("เลือกคลิป") }
            }
        } else {
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp, 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(groups.size) { gi ->
                    val g = groups[gi]
                    WhiteCard {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("คลิป ${gi + 1}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    // ลบทั้งกลุ่ม
                                    val start = gi * perClip
                                    repeat(g.size) { Draft.uris.removeAt(start) }
                                    Draft.hints.clear(); Draft.links.clear()
                                }) { Text("ลบ", color = Muted) }
                            }
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                g.forEachIndexed { si, u ->
                                    // แตะซีน = เลื่อนไปไว้ก่อนหน้า 1 ตำแหน่ง
                                    Thumb(u.toString(), Modifier.width(60.dp).height(96.dp), "ซีน ${si + 1}",
                                        onClick = if (si == 0) null else ({
                                            val a = gi * perClip + si
                                            val tmp = Draft.uris[a - 1]
                                            Draft.uris[a - 1] = Draft.uris[a]
                                            Draft.uris[a] = tmp
                                        }))
                                }
                                Spacer(Modifier.width(4.dp))
                                if (g.size > 1) OutlinedButton(onClick = {
                                    // หมุนลำดับซีน: ซีนแรกไปไว้ท้าย
                                    val start = gi * perClip
                                    val first = Draft.uris.removeAt(start)
                                    Draft.uris.add(start + g.size - 1, first)
                                }) { Text("สลับ") }
                            }
                            OutlinedTextField(
                                value = Draft.hints[gi] ?: "",
                                onValueChange = { Draft.hints[gi] = it },
                                label = { Text("สินค้า / จุดขาย (ไม่ใส่ก็ได้)") },
                                supportingText = if (g.size > 2) ({ Text("แตะรูปซีนเพื่อเลื่อนไปข้างหน้า") }) else null,
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = Draft.links[gi] ?: "",
                                onValueChange = { Draft.links[gi] = it },
                                label = { Text("ลิงก์ Shopee (ไม่ใส่ก็ได้)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }

        if (Draft.uris.isNotEmpty()) {
            Column(
                Modifier.background(Color.White).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pick() }, modifier = Modifier.weight(1f).height(48.dp)) { Text("+ เพิ่มคลิป") }
                    Button(
                        onClick = {
                            scope.launch {
                                copying = "กำลังเตรียมไฟล์…"
                                val n0 = Repo.nextNumber()
                                val snapshot = Draft.uris.chunked(perClip)
                                val hints = snapshot.indices.map { Draft.hints[it] ?: "" }
                                val links = snapshot.indices.map { Draft.links[it] ?: "" }
                                try {
                                    val jobs = withContext(Dispatchers.IO) {
                                        snapshot.mapIndexed { gi, g ->
                                            val id = UUID.randomUUID().toString()
                                            val paths = g.mapIndexed { si, u ->
                                                val f = File(Repo.inDir(), "${id}_$si.mp4")
                                                ctx.contentResolver.openInputStream(u)!!.use { input ->
                                                    f.outputStream().use { input.copyTo(it) }
                                                }
                                                f.absolutePath
                                            }
                                            Job(
                                                id = id,
                                                title = hints[gi].ifBlank { "คลิป ${n0 + gi}" },
                                                scenes = paths,
                                                hint = hints[gi],
                                                shopeeLink = links[gi].trim(),
                                            )
                                        }
                                    }
                                    Repo.add(jobs)
                                    MergeWorker.enqueue(ctx)
                                    Draft.clear()
                                    onStarted()
                                } catch (e: Exception) {
                                    Toast.makeText(ctx, "อ่านไฟล์ไม่ได้: ${e.message}", Toast.LENGTH_LONG).show()
                                } finally {
                                    copying = null
                                }
                            }
                        },
                        modifier = Modifier.weight(2f).height(48.dp),
                    ) { Text("เริ่มรวม ${groups.size} คลิป", fontWeight = FontWeight.Bold) }
                }
                Text(
                    "กดแล้วปิดแอปได้เลย เสร็จแล้วจะแจ้งเตือน", color = Muted, fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }
        }
    }

    copying?.let { msg ->
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text(msg) },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
        )
    }
}

// ---------- 2. กำลังรวม ----------
@Composable
fun QueueScreen(onOpenResults: () -> Unit) {
    val ctx = LocalContext.current
    val jobs by Repo.jobs.collectAsState()
    val active = jobs.filter { it.status in Status.ACTIVE }
    val failed = jobs.filter { it.status == Status.FAILED }
    val readyCount = jobs.count { it.status == Status.DONE && !it.posted }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp, 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Ink).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("เหลือในคิว", color = Color(0xFFC9C9CE), fontSize = 14.sp)
                Text("${active.size} คลิป", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (active.isEmpty()) "ไม่มีงานค้าง" else "ปิดแอปหรือล็อกจอได้เลย เสร็จแล้วจะเด้งแจ้งเตือน",
                    color = Color(0xFFC9C9CE), fontSize = 13.sp,
                )
            }
        }
        items(active, key = { it.id }) { j ->
            WhiteCard {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(j.title, fontWeight = FontWeight.Bold)
                    when (j.status) {
                        Status.QUEUED -> Text("รอคิว", color = Muted, fontSize = 13.sp)
                        Status.MERGING -> {
                            Text("กำลังต่อ ${j.scenes.size} ซีน · ${(j.progress * 100).toInt()}%", color = Accent, fontSize = 13.sp)
                            LinearProgressIndicator(progress = { j.progress }, modifier = Modifier.fillMaxWidth(), color = Accent)
                        }
                        Status.CAPTIONING -> {
                            Text("AI กำลังเขียนแคปชั่น + แฮชแทก", color = Info, fontSize = 13.sp)
                            LinearProgressIndicator(Modifier.fillMaxWidth(), color = Info)
                        }
                    }
                }
            }
        }
        if (failed.isNotEmpty()) {
            item { Text("ไม่สำเร็จ", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp)) }
            items(failed, key = { it.id }) { j ->
                WhiteCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(j.title, fontWeight = FontWeight.Bold)
                        Text(j.error ?: "", color = Accent, fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                Repo.update(j.id) { it.copy(status = Status.QUEUED, error = null, progress = 0f) }
                                MergeWorker.enqueue(ctx)
                            }) { Text("ลองใหม่") }
                            OutlinedButton(onClick = { Repo.delete(j.id) }) { Text("ลบ") }
                        }
                    }
                }
            }
        }
        if (readyCount > 0) item {
            OutlinedButton(onClick = onOpenResults, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text("ดูคลิปที่เสร็จแล้ว ($readyCount)")
            }
        }
    }
}

// ---------- 3. พร้อมโพสต์ ----------
@Composable
fun ResultsScreen(onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val jobs by Repo.jobs.collectAsState()
    var showPosted by remember { mutableStateOf(false) }
    val done = jobs.filter { it.status == Status.DONE }.sortedByDescending { it.createdAt }
    val list = done.filter { it.posted == showPosted }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!showPosted, { showPosted = false }, { Text("รอโพสต์ (${done.count { !it.posted }})") })
            FilterChip(showPosted, { showPosted = true }, { Text("โพสต์แล้ว (${done.count { it.posted }})") })
        }
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (showPosted) "ยังไม่มีคลิปที่โพสต์แล้ว" else "ยังไม่มีคลิปพร้อมโพสต์", color = Muted)
            }
        }
        LazyColumn(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp, 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(list, key = { it.id }) { j ->
                WhiteCard {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box {
                            Thumb(j.output, Modifier.width(72.dp).height(128.dp), onClick = { onOpen(j.id) })
                            Icon(
                                Icons.Default.PlayArrow, "ดูคลิป", tint = Color.White,
                                modifier = Modifier.align(Alignment.Center).size(32.dp),
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(j.title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            if (j.caption.isNotBlank()) Text(j.caption, fontSize = 13.sp, maxLines = 4)
                            if (j.hashtags.isNotEmpty()) Text(j.hashtags.joinToString(" "), color = Info, fontSize = 12.sp, maxLines = 2)
                            j.error?.let { Text(it, color = Accent, fontSize = 12.sp) }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(onClick = { Share.copy(ctx, j) }, modifier = Modifier.weight(1f)) { Text("คัดลอก") }
                                Button(onClick = { Share.share(ctx, j) }, modifier = Modifier.weight(1f)) { Text("แชร์") }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------- 4. รายละเอียดคลิป ----------
@SuppressLint("ClickableViewAccessibility")
@Composable
fun DetailScreen(id: String, onDeleted: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val jobs by Repo.jobs.collectAsState()
    val j = jobs.firstOrNull { it.id == id }
    if (j == null) {
        LaunchedEffect(Unit) { onDeleted() }
        return
    }
    var regenerating by remember { mutableStateOf(false) }
    var captionText by remember(j.id, j.caption) { mutableStateOf(j.caption) }
    var tagsText by remember(j.id, j.hashtags) { mutableStateOf(j.hashtags.joinToString(" ")) }
    var linkText by remember(j.id) { mutableStateOf(j.shopeeLink) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val path = j.output
            Box(Modifier.width(160.dp).height(284.dp).clip(RoundedCornerShape(14.dp)).background(Ink)) {
                if (path != null) AndroidView(
                    factory = { c ->
                        VideoView(c).apply {
                            setVideoPath(path)
                            setOnPreparedListener { mp -> mp.isLooping = true; seekTo(1) }
                            setOnTouchListener { v, e ->
                                if (e.action == MotionEvent.ACTION_UP) {
                                    val vv = v as VideoView
                                    if (vv.isPlaying) vv.pause() else vv.start()
                                }
                                true
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${j.scenes.size} ซีน · 9:16", color = Muted, fontSize = 13.sp)
                Text("แตะวิดีโอเพื่อเล่น/หยุด", color = Muted, fontSize = 12.sp)
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = {
                    val ok = Share.ensureInGallery(ctx, j)
                    Toast.makeText(ctx, if (ok) "บันทึกลง Movies/RuamClip แล้ว" else "บันทึกไม่สำเร็จ", Toast.LENGTH_SHORT).show()
                }, modifier = Modifier.fillMaxWidth()) { Text("บันทึกลงเครื่อง") }
            }
        }

        WhiteCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("แคปชั่น", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    OutlinedButton(
                        enabled = !regenerating && j.output != null,
                        onClick = {
                            regenerating = true
                            scope.launch {
                                try {
                                    val r = Captioner.generate(ctx, File(j.output!!), j.hint)
                                    Repo.update(j.id) { it.copy(caption = r.caption, hashtags = r.hashtags, error = null) }
                                } catch (e: Exception) {
                                    Repo.update(j.id) { it.copy(error = e.message) }
                                } finally {
                                    regenerating = false
                                }
                            }
                        },
                    ) {
                        if (regenerating) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Text("ให้ AI เขียนใหม่")
                    }
                }
                j.error?.let { Text(it, color = Accent, fontSize = 12.sp) }
                OutlinedTextField(
                    value = captionText,
                    onValueChange = { captionText = it; Repo.update(j.id) { o -> o.copy(caption = it) } },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                )
                Text("แฮชแทก (เว้นวรรคคั่น)", fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = tagsText,
                    onValueChange = {
                        tagsText = it
                        val tags = it.split(" ", "\n").map(Captioner::normalizeTag).filter { t -> t.length > 1 }
                        Repo.update(j.id) { o -> o.copy(hashtags = tags) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = Info),
                )
                Text("ลิงก์ Shopee (ใส่ในแคปชั่น Facebook / YouTube)", fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = linkText,
                    onValueChange = { linkText = it; Repo.update(j.id) { o -> o.copy(shopeeLink = it.trim()) } },
                    singleLine = true,
                    placeholder = { Text("https://s.shopee.co.th/...") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        OutlinedButton(onClick = { Share.copy(ctx, j) }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("คัดลอกแคปชั่น + แฮชแทก")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { Share.toTikTok(ctx, j) },
                colors = ButtonDefaults.buttonColors(containerColor = Ink),
                modifier = Modifier.weight(1f).height(48.dp),
            ) { Text("แชร์ไป TikTok") }
            Button(
                onClick = { Share.toShopee(ctx, j) },
                modifier = Modifier.weight(1f).height(48.dp),
            ) { Text("แชร์ไป Shopee") }
        }
        Text("TikTok: บันทึกลงเครื่องให้อัตโนมัติ ไว้อัปขึ้น Shopee ต่อ", color = Muted, fontSize = 12.sp)
        OutlinedButton(onClick = { Share.toYouTube(ctx, j) }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("แชร์ไป YouTube Shorts")
        }
        FacebookSection(j)
        TextButton(onClick = { Share.share(ctx, j) }, modifier = Modifier.fillMaxWidth()) { Text("แชร์ไปแอปอื่น") }
        TextButton(
            onClick = { Share.setPosted(ctx, j, !j.posted) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (j.posted) "ย้ายกลับไป \"รอโพสต์\"" else "✓ ทำเครื่องหมายว่าโพสต์แล้ว", color = Good) }
        TextButton(
            onClick = { Repo.delete(j.id); onDeleted() },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("ลบคลิปนี้", color = Muted) }
        Spacer(Modifier.height(24.dp))
    }
}

// ---------- ตั้งค่า ----------
@Composable
fun SettingsScreen() {
    val ctx = LocalContext.current
    var key by remember { mutableStateOf(Prefs.apiKey(ctx)) }
    var model by remember { mutableStateOf(Prefs.model(ctx)) }
    var tone by remember { mutableStateOf(Prefs.tone(ctx)) }
    var noPrice by remember { mutableStateOf(Prefs.noPrice(ctx)) }
    var fixed by remember { mutableStateOf(Prefs.fixedTags(ctx)) }
    var tagCount by remember { mutableIntStateOf(Prefs.tagCount(ctx)) }
    var trim by remember { mutableStateOf(Prefs.trimSilence(ctx)) }
    var silenceMs by remember { mutableIntStateOf(Prefs.silenceMs(ctx)) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        WhiteCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("AI เขียนแคปชั่น (Gemini ฟรี)", fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = key, onValueChange = { key = it; Prefs.set(ctx, "apiKey", it.trim()) },
                    label = { Text("Gemini API key") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
                }) { Text("ขอ API key ฟรีที่ Google AI Studio") }
                OutlinedTextField(
                    value = model, onValueChange = { model = it; Prefs.set(ctx, "model", it.trim()) },
                    label = { Text("ชื่อโมเดล") }, singleLine = true,
                    supportingText = { Text("ค่าเริ่มต้น ${Prefs.DEFAULT_MODEL} (ใช้รุ่น Flash ล่าสุดให้อัตโนมัติ)") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        WhiteCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("สไตล์แคปชั่น", fontWeight = FontWeight.Bold)
                Prefs.TONES.forEach { t ->
                    FilterChip(tone == t, { tone = t; Prefs.set(ctx, "tone", t) }, { Text(t) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("ไม่พูดถึงราคา")
                        Text("กันโดนกฎชุมชน", color = Muted, fontSize = 12.sp)
                    }
                    Switch(noPrice, { noPrice = it; Prefs.set(ctx, "noPrice", it) })
                }
                Text("จำนวนแฮชแทก")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(3, 5, 8).forEach { n ->
                        FilterChip(tagCount == n, { tagCount = n; Prefs.set(ctx, "tagCount", n) }, { Text("$n") })
                    }
                }
                OutlinedTextField(
                    value = fixed, onValueChange = { fixed = it; Prefs.set(ctx, "fixedTags", it) },
                    label = { Text("แฮชแทกที่ใส่ทุกคลิป") },
                    placeholder = { Text("#shopeeaffiliate #ของดีบอกต่อ") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        WhiteCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("ตัดช่วงเงียบอัตโนมัติ", fontWeight = FontWeight.Bold)
                        Text("ตัดตอนต้น ท้าย และรอยต่อซีนที่ไม่มีเสียง", color = Muted, fontSize = 12.sp)
                    }
                    Switch(trim, { trim = it; Prefs.set(ctx, "trimSilence", it) })
                }
                if (trim) {
                    Text("ตัดเมื่อเงียบนานกว่า")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(300 to "0.3 วิ", 500 to "0.5 วิ", 800 to "0.8 วิ", 1200 to "1.2 วิ").forEach { (ms, label) ->
                            FilterChip(silenceMs == ms, { silenceMs = ms; Prefs.set(ctx, "silenceMs", ms) }, { Text(label) })
                        }
                    }
                    Text("ค่าน้อย = ตัดถี่ คลิปกระชับ แต่อาจกระตุกกลางประโยค", color = Muted, fontSize = 12.sp)
                }
            }
        }
        FacebookSettings()
        WhiteCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("ตั้งค่าให้ Xiaomi ไม่ปิดแอปตอนรวมคลิป", fontWeight = FontWeight.Bold)
                Text(
                    "1. กดปุ่มด้านล่าง → \"ประหยัดแบตเตอรี่\" → เลือก \"ไม่จำกัด\"\n" +
                        "2. เปิด \"เริ่มอัตโนมัติ\" (Autostart)\n" +
                        "3. ในหน้าแอปล่าสุด กดค้างที่แอปนี้ → กดรูปแม่กุญแจ",
                    fontSize = 13.sp, color = Muted,
                )
                Button(onClick = { openAppSettings(ctx) }, modifier = Modifier.fillMaxWidth()) { Text("เปิดหน้าตั้งค่าแอป") }
                OutlinedButton(onClick = { requestIgnoreBattery(ctx) }, modifier = Modifier.fillMaxWidth()) {
                    Text("ขอยกเว้นการประหยัดแบต")
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

fun openAppSettings(ctx: Context) {
    ctx.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}

@SuppressLint("BatteryLife")
fun requestIgnoreBattery(ctx: Context) {
    try {
        ctx.startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: Exception) {
        openAppSettings(ctx)
    }
}

// ---------- Facebook ----------
@Composable
fun FacebookSection(j: Job) {
    val ctx = LocalContext.current
    val pages = remember { Facebook.pages(ctx) }
    WhiteCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("ลง Facebook Reels", fontWeight = FontWeight.Bold)
            if (pages.isEmpty()) {
                Text("ยังไม่ได้เชื่อมเพจ ไปที่ ตั้งค่า → Facebook", color = Muted, fontSize = 13.sp)
                return@Column
            }
            val dur by produceState(0, j.output) {
                value = withContext(Dispatchers.IO) { j.output?.let { Thumbs.durationSec(ctx, it) } ?: 0 }
            }
            val selected = remember { mutableStateListOf<String>().apply { addAll(Prefs.fbSelected(ctx)) } }
            pages.forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(p.id in selected, { on ->
                        if (on) selected.add(p.id) else selected.remove(p.id)
                        Prefs.set(ctx, "fbSelected", selected.joinToString(","))
                    })
                    Column(Modifier.weight(1f)) {
                        Text(p.name, fontSize = 14.sp)
                        j.fbPosts[p.id]?.let { st ->
                            Text(st, fontSize = 12.sp, color = when {
                                st.startsWith("✓") -> Good
                                st.startsWith("✗") -> Accent
                                else -> Info
                            })
                        }
                    }
                }
            }
            if (dur > 90) Text("คลิปยาว $dur วินาที Reels ผ่านระบบนี้รับได้ไม่เกิน 90 วินาที", color = Accent, fontSize = 12.sp)
            if (j.shopeeLink.isBlank()) Text("ยังไม่ได้ใส่ลิงก์ Shopee (ใส่ได้ในช่องด้านบน)", color = Muted, fontSize = 12.sp)
            Button(
                enabled = selected.isNotEmpty() && dur in 3..90,
                onClick = {
                    FbWorker.enqueue(ctx, j.id, selected.toList())
                    Toast.makeText(ctx, "เริ่มโพสต์แล้ว ปิดแอปได้เลย", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text("โพสต์ Reels ไป ${selected.size} เพจ") }
        }
    }
}

@Composable
fun FacebookSettings() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var appId by remember { mutableStateOf(Prefs.fbAppId(ctx)) }
    var secret by remember { mutableStateOf(Prefs.fbAppSecret(ctx)) }
    var token by remember { mutableStateOf("") }
    var pages by remember { mutableStateOf(Facebook.pages(ctx)) }
    var loading by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    WhiteCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Facebook (ลง Reels หลายเพจ)", fontWeight = FontWeight.Bold)
            if (pages.isNotEmpty()) {
                Text("เชื่อมแล้ว ${pages.size} เพจ: " + pages.joinToString(", ") { it.name }, color = Good, fontSize = 13.sp)
            }
            Text(
                "ตั้งค่าครั้งเดียว:\n" +
                    "1. เปิด developers.facebook.com → My Apps → Create App (เลือกแบบ Business / อื่นๆ)\n" +
                    "2. ในแอปที่สร้าง ไป App settings → Basic คัดลอก App ID และ App Secret มาวางด้านล่าง\n" +
                    "3. เปิด Graph API Explorer เลือกแอปของคุณ → เพิ่มสิทธิ์ pages_show_list, pages_read_engagement, pages_manage_posts → Generate Access Token → เลือกทุกเพจ\n" +
                    "4. คัดลอก token มาวาง แล้วกด \"โหลดรายชื่อเพจ\"",
                fontSize = 12.sp, color = Muted,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://developers.facebook.com/apps")))
                }, modifier = Modifier.weight(1f)) { Text("My Apps", fontSize = 12.sp) }
                OutlinedButton(onClick = {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://developers.facebook.com/tools/explorer/")))
                }, modifier = Modifier.weight(1f)) { Text("Graph Explorer", fontSize = 12.sp) }
            }
            OutlinedTextField(
                value = appId, onValueChange = { appId = it; Prefs.set(ctx, "fbAppId", it.trim()) },
                label = { Text("App ID") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = secret, onValueChange = { secret = it; Prefs.set(ctx, "fbAppSecret", it.trim()) },
                label = { Text("App Secret") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = token, onValueChange = { token = it },
                label = { Text("User Access Token") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
            )
            Button(
                enabled = !loading && token.isNotBlank(),
                onClick = {
                    loading = true; msg = null
                    scope.launch {
                        try {
                            pages = Facebook.loadPages(ctx, token)
                            msg = "โหลดได้ ${pages.size} เพจ"
                            token = ""
                        } catch (e: Exception) {
                            msg = e.message
                        } finally {
                            loading = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White) else Text("โหลดรายชื่อเพจ") }
            msg?.let { Text(it, fontSize = 12.sp, color = if (it.startsWith("โหลดได้")) Good else Accent) }
        }
    }
}
