<p align="center">
  <img src="app/src/main/res/drawable/app_icon.jpg" alt="EmbyDownloader" width="128" height="128">
</p>

<h1 align="center">EmbyDownloader（Android）</h1>

<p align="center">
  Android 端 Emby 媒体下载工具<br>
  搜索、分集多选、轨道混流下载、断点续传与自定义保存目录
</p>

<p align="center">
  <img alt="Platform" src="https://img.shields.io/badge/platform-Android-3DDC84?logo=android&logoColor=white">
  <img alt="MinSDK" src="https://img.shields.io/badge/minSdk-30-green">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.2-7F52FF?logo=kotlin&logoColor=white">
  <img alt="Compose" src="https://img.shields.io/badge/Jetpack%20Compose-Material3-4285F4?logo=jetpackcompose&logoColor=white">
  <img alt="License" src="https://img.shields.io/badge/license-GPL--3.0-blue">
</p>

> 本文件位于仓库的 **`android` 分支**，内容为独立的 Android 工程。  
> Windows 桌面版请查看 [`master`](https://github.com/JiuJiaPX/EmbyDownloader/tree/master) 分支。

---

## 项目简介

**EmbyDownloader** Android 版是用 **Kotlin + Jetpack Compose** 编写的 Emby 客户端，用于登录服务器、搜索影片/音乐，并将内容下载到本机公共下载目录或自定义文件夹。

主要能力：

- 登录 Emby，支持记住多个账号
- 按关键词搜索影片 / 音乐，封面网格展示
- 剧集按季筛选、多选分集后加入传输队列
- **MKV 轨道选择**：可分别选择视频轨 / 音轨 / 字幕轨，由服务器混流后再下载（设置中可开关）
- 传输队列：暂停 / 继续 / 取消 / 重试；失败自动重连
- 意外中断（进程被杀）后，同账号再次登录可选择断点续传或放弃
- 自定义下载目录（系统文件夹选择器 / SAF）；默认 `Download/EmbyDownload`
- 深色 / 浅色 / 跟随系统主题

---

## 与 Windows 版的关系

本仓库同时维护：

| 分支 | 平台 | 说明 |
|------|------|------|
| [`master`](https://github.com/JiuJiaPX/EmbyDownloader/tree/master) | Windows | JavaFX 桌面端（含可选 mihomo 代理等） |
| [`android`](https://github.com/JiuJiaPX/EmbyDownloader/tree/android) | Android | 本工程（Compose） |

Android 分支为 **orphan 独立树**，检出本分支即可用 Android Studio 打开，不依赖 Windows 源码。

---

## 环境要求

| 项目 | 说明 |
|------|------|
| 系统 | Android 11+（`minSdk 30`） |
| 开发 | Android Studio（推荐最新稳定版）+ JDK 11+ |
| 网络 | 可访问的 Emby 服务器地址与账号 |

---

## 用法

### 获取代码

```bash
git clone -b android https://github.com/JiuJiaPX/EmbyDownloader.git EmbyDownloader-android
cd EmbyDownloader-android
```

已有仓库时：

```bash
git fetch origin
git checkout android
```

### 开发运行

1. 用 Android Studio 打开本目录  
2. 等待 Gradle Sync 完成  
3. 连接真机或启动模拟器，运行 `app` 模块  

命令行：

```bash
# Windows
.\gradlew.bat :app:assembleDebug

# macOS / Linux
./gradlew :app:assembleDebug
```

安装包输出：`app/build/outputs/apk/debug/app-debug.apk`

### 日常使用流程

1. 填写 Emby 服务器地址、用户名、密码并登录（可勾选记住账号）
2. 首页搜索影片或音乐，点进结果列表
3. 勾选要下载的内容，加入传输队列  
   - 若开启「选择轨道下载」且源为 MKV，会先弹出轨选择对话框
4. 在「传输」页查看进度，可暂停 / 继续 / 取消 / 重试  
   - 选轨模式：先下载完整文件，再本机混流为设置中的格式（默认 MKV，可选 MP4），成功后删除源文件以减小占用
     （传输流量仍按源文件完整大小计算）
5. 在「设置」中可修改：主题、下载目录、是否轨道下载、退出登录

---

## 下载落盘位置

| 模式 | 路径说明 |
|------|----------|
| 默认 | `Download/EmbyDownload/`；剧集为 `Download/EmbyDownload/{剧集名}/` |
| 自定义 | 设置 → 下载位置 → 系统文件夹选择器，选中后具备持久读写权限 |

下载中可见 `*.part` 临时文件，完成后改名为最终文件名。选轨下载混流期间会短暂保留完整源文件，混流成功后再删除。

---

## 技术栈

- Kotlin / Jetpack Compose（Material 3）
- Navigation Compose、ViewModel、DataStore
- OkHttp、Gson、Coil
- MediaStore / SAF（DocumentFile）落盘
- FFmpeg-Kit（本机选轨混流为 MP4）
- 前台 Service + 通知栏进度

---

## 目录结构（简要）

```text
EmbyDownloader-android/
├── app/src/main/java/com/dud/embydownloader/
│   ├── data/           # 会话、设置、中断任务持久化
│   ├── download/       # 传输队列、前台服务、落盘
│   ├── emby/           # Emby API 与模型
│   └── ui/             # 登录 / 首页 / 选集 / 传输 / 设置
├── app/src/main/res/
├── gradle/
└── README.md
```

---

## 许可证

与主仓库一致，采用 **GNU General Public License v3.0 (GPL-3.0)**。

完整条款见仓库 [`master` 分支的 LICENSE](https://github.com/JiuJiaPX/EmbyDownloader/blob/master/LICENSE)。

> 使用时请自行遵守 Emby 服务条款。

---

## 致谢

- [Emby](https://emby.media/)
- Jetpack Compose / Material 3 / Kotlin / AndroidX 生态
- Windows 桌面版同系列项目：[EmbyDownload](https://github.com/JiuJiaPX/EmbyDownloader)
