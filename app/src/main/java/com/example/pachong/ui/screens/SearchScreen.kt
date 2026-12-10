package com.example.pachong.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.pachong.data.BiliApi
import com.example.pachong.data.ImageLoaders
import com.example.pachong.data.SearchHistory
import com.example.pachong.data.VideoItem
import com.example.pachong.ui.components.LoadingBox
import com.example.pachong.ui.components.MessageBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** B站搜索页：视频 / 番剧 / 影视 三路搜索 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    sessdata: String?,
    onVideoClick: (VideoItem) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var keyword by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }
    var history by remember { mutableStateOf(SearchHistory.list()) }

    fun doSearch() {
        if (keyword.isBlank()) return
        loading = true
        errorMsg = ""
        scope.launch {
            try {
                results = withContext(Dispatchers.IO) { BiliApi.searchVideos(keyword, sessdata) }
                SearchHistory.add(keyword)
                history = SearchHistory.list()
            } catch (e: Exception) {
                results = emptyList()
                errorMsg = e.message ?: "搜索失败"
            }
            loading = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    OutlinedTextField(
                        value = keyword,
                        onValueChange = { keyword = it },
                        placeholder = { Text("搜索B站视频 / 番剧 / 电影") },
                        singleLine = true,
                        keyboardActions = KeyboardActions(onSearch = { doSearch() }),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        modifier = Modifier.fillMaxWidth(),
                        trailingIcon = {
                            TextButton(onClick = { doSearch() }, enabled = keyword.isNotBlank()) { Text("搜索") }
                        }
                    )
                },
                navigationIcon = { TextButton(onClick = onBack) { Text("返回") } }
            )
        }
    ) { padding ->
        when {
            loading -> LoadingBox(Modifier.padding(padding))
            results.isEmpty() && errorMsg.isNotEmpty() -> MessageBox(errorMsg, isError = true, modifier = Modifier.padding(padding))
            results.isEmpty() && history.isNotEmpty() -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("搜索历史", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            SearchHistory.clear()
                            history = emptyList()
                        }) { Text("清空") }
                    }
                }
                items(history, key = { it }) { kw ->
                    TextButton(
                        onClick = { keyword = kw; doSearch() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(kw, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            results.isEmpty() -> MessageBox("输入关键词搜索视频", modifier = Modifier.padding(padding))
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(results, key = { it.bvid + it.epId }) { v ->
                    Card(
                        onClick = { onVideoClick(v) },
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                    ) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(
                                model = v.coverUrl,
                                contentDescription = v.title,
                                contentScale = ContentScale.Crop,
                                imageLoader = ImageLoaders.bili(context),
                                modifier = Modifier.size(width = 128.dp, height = 76.dp).clip(RoundedCornerShape(8.dp))
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    v.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (v.upName.isNotEmpty()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        v.upName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
