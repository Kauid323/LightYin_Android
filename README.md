# LightYin_Android

轻音是一个 Kotlin + Jetpack Compose Android 客户端，使用 **Miuix 0.9.5-rc06** 绘制界面。推荐、关注、频道和搜索列表都可打开独立的全屏竖屏播放 Activity。

## 功能

- 首页双 Tab：推荐、纪录片；推荐视频以双列瀑布流显示封面、标题、作者头像与名称、点赞数、评论数和时长。
- 底栏：首页、关注、发现、我的。
- 搜索入口单独使用 `SearchActivity`；发现频道从接口加载，点进频道后显示对应视频流。
- Media3 ExoPlayer 播放列表视频；上下滑动切片、点按暂停、静音、进度拖动、失败重试。离开播放页暂停并释放播放器，回到列表保留原位置。
- API 注册目前按 `DSH-Go/jx_device_register.py` 的参考参数运行（Pixel 6 / Android 13 / 脚本中的 openudid）；gzip + ttEncrypt 载荷和 device_register 签名由 Kotlin 实现。服务端返回的 device_id、install_id 和 device_token 保存在本机应用私有目录；token 随业务请求放入 x-tt-dt，并默认每 6 小时轮换。请求签名保留纯 Kotlin X-Gorgon、X-Argus、X-Ladon 实现。
- 点赞与收藏保存在本机；分享进入系统分享面板。评论按钮打开作品原页面。搜索、频道、播放等二级页各自使用 Android Activity。
- “我的”页可跳转到抖音精选官方应用登录；官方应用的登录态不会自动共享给轻音。未安装时打开官方应用下载页。
- GitHub Actions 在 push 与手动触发时构建带独立仓库密钥签名的 Release APK，并上传构建产物。

## 构建

需要 JDK 21、Android SDK Platform 37.2 和网络连接：

```sh
./gradlew assembleRelease
```

Release APK 输出：`app/build/outputs/apk/release/app-release.apk`。GitHub Actions 使用 `ANDROID_KEYSTORE_BASE64` 与 `ANDROID_KEYSTORE_PASSWORD` Secrets 签名；发布密钥不在仓库内。

## 接口说明

首次请求会按 Python 参考脚本的固定测试参数调用 device_register；注册载荷 gzip 后再做 ttEncrypt，并带 X-Gorgon、X-Argus、X-Ladon、X-SS-STUB 与 X-SS-REQ-TICKET。服务端回传的 device_id、install_id 和 device_token 仅保存在当前应用私有存储；token 作为 x-tt-dt 用于后续请求。设备注册返回无效标识时会显示错误，默认每 6 小时再尝试注册。网络服务仍可能要求账号登录或返回验证挑战；应用展示服务端提示，不模拟登录状态。登录入口由用户主动打开官方应用。

纪录片频道参数按 `channel_name=纪录片` 请求；该频道当前未能在匿名环境验证出有效内容。发现频道数据来自 `/yumme/v1/base/kingkong/list/`，分类视频流通过 `/yumme/v2/feed/` 请求。

## UI skills

开发时使用 [miuix-skill](https://github.com/limczhh/miuix-skill) 的 `miuix-components` 与 `miuix-guidelines`。主 Tab 和搜索结果使用淡入/滑动/缩放过渡，播放器状态与喜欢按钮使用弹簧缩放反馈；播放页采用 Miuix Dark Theme、Miuix `Scaffold`、`IconButton`、符号图标和 `Slider`。Miuix 是社区维护的 Compose UI 组件库，不是小米官方组件库。

## License

本项目按 GNU GPL v3.0 或更高版本发布，完整文本见 [LICENSE](LICENSE)。
