package com.example.pachong

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.padding
import com.example.pachong.data.DouyinItem
import com.example.pachong.data.DouyinSession
import com.example.pachong.data.DownloadManager
import com.example.pachong.data.DownloadPrefs
import com.example.pachong.data.SearchHistory
import com.example.pachong.data.XItem
import com.example.pachong.data.XProxyPrefs
import com.example.pachong.ui.screens.BiliListScreen
import com.example.pachong.ui.screens.DouyinLoginScreen
import com.example.pachong.ui.screens.DouyinScreen
import com.example.pachong.ui.screens.DownloadScreen
import com.example.pachong.ui.screens.LocalPlayerScreen
import com.example.pachong.ui.screens.LoginScreen
import com.example.pachong.ui.screens.PlaySource
import com.example.pachong.ui.screens.PlayerScreen
import com.example.pachong.ui.screens.SearchScreen
import com.example.pachong.ui.screens.XScreen
import com.example.pachong.ui.theme.PachongTheme

class MainActivity : ComponentActivity() {
    override fun onStop() {
        super.onStop()
        DownloadManager.flush()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        DownloadManager.init(this)
        DownloadPrefs.init(this)
        SearchHistory.init(this)
        XProxyPrefs.init(this)
        val sp = getSharedPreferences("bili", MODE_PRIVATE)
        val savedSessdata = sp.getString("sessdata", null)
        setContent {
            PachongTheme {
                var sessdata by remember { mutableStateOf(savedSessdata) }
                // 路由栈：栈底是 home，栈顶是当前页面
                val backStack = remember { mutableStateListOf("home") }
                var playerSource by remember { mutableStateOf<PlaySource?>(null) }
                var localUri by remember { mutableStateOf("") }
                var localTitle by remember { mutableStateOf("") }
                // 提到路由层：切到登录页再返回时，分类 Tab 与抖音解析结果不丢
                var homeTab by remember { mutableStateOf(0) }
                val douyinItems = remember { mutableStateListOf<DouyinItem>() }
                val xItems = remember { mutableStateListOf<XItem>() }
                var douyinLoggedIn by remember { mutableStateOf(DouyinSession.isLoggedIn()) }

                fun go(route: String) { backStack.add(route) }
                fun goPlayer(source: PlaySource) { playerSource = source; backStack.add("player") }
                fun back() { if (backStack.size > 1) backStack.removeAt(backStack.size - 1) }

                // 物理返回键：弹栈
                BackHandler(enabled = backStack.size > 1) { back() }

                when (val route = backStack.last()) {
                    "login" -> LoginScreen(
                        onBack = { back() },
                        onLoggedIn = { cookie ->
                            sessdata = cookie
                            sp.edit().putString("sessdata", cookie).apply()
                            Toast.makeText(this@MainActivity, "登录成功", Toast.LENGTH_SHORT).show()
                            back()
                        }
                    )
                    "search" -> SearchScreen(
                        sessdata = sessdata,
                        onVideoClick = { goPlayer(PlaySource.Bili(it, sessdata)) },
                        onBack = { back() }
                    )
                    "download" -> DownloadScreen(
                        sessdata = sessdata,
                        onBack = { back() },
                        onPlayLocal = { uri, title ->
                            localUri = uri
                            localTitle = title
                            go("local")
                        }
                    )
                    "local" -> LocalPlayerScreen(
                        uriString = localUri,
                        title = localTitle,
                        onBack = { back() }
                    )
                    "player" -> playerSource?.let { s ->
                        PlayerScreen(source = s, onBack = { back() })
                    }
                    "douyinlogin" -> DouyinLoginScreen(
                        onBack = { back() },
                        onLoggedIn = {
                            douyinLoggedIn = true
                            Toast.makeText(this@MainActivity, "抖音登录成功", Toast.LENGTH_SHORT).show()
                            back()
                        }
                    )
                    else -> {
                        Scaffold(
                            bottomBar = {
                                NavigationBar {
                                    NavigationBarItem(
                                        selected = homeTab == 0,
                                        onClick = { homeTab = 0 },
                                        icon = { Text("B站", color = if (homeTab == 0) Color.Unspecified else Color.Gray) }
                                    )
                                    NavigationBarItem(
                                        selected = homeTab == 1,
                                        onClick = { homeTab = 1 },
                                        icon = { Text("抖音", color = if (homeTab == 1) Color.Unspecified else Color.Gray) }
                                    )
                                    NavigationBarItem(
                                        selected = homeTab == 2,
                                        onClick = { homeTab = 2 },
                                        icon = { Text("X", color = if (homeTab == 2) Color.Unspecified else Color.Gray) }
                                    )
                                }
                            }
                        ) { padding ->
                            if (homeTab == 0) {
                                BiliListScreen(
                                    sessdata = sessdata,
                                    onVideoClick = { goPlayer(PlaySource.Bili(it, sessdata)) },
                                    onLoginClick = { go("login") },
                                    onSearchClick = { go("search") },
                                    onDownloadClick = { go("download") },
                                    modifier = Modifier.padding(padding)
                                )
                            } else if (homeTab == 1) {
                                DouyinScreen(
                                    loggedIn = douyinLoggedIn,
                                    onLoginClick = { go("douyinlogin") },
                                    items = douyinItems,
                                    onPlay = { goPlayer(PlaySource.Douyin(it)) },
                                    modifier = Modifier.padding(padding)
                                )
                            } else {
                                XScreen(
                                    items = xItems,
                                    onPlay = { item, quality -> goPlayer(PlaySource.X(item, quality)) },
                                    modifier = Modifier.padding(padding)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
