# FastDrop · 手机 → 电视 文件快传

把手机上的文件（安装包、视频、照片）用一个网页直接传到电视上，不用数据线、不用装手机 App。
电视端是一个几十 KB 的安卓应用，打开后显示网址和二维码，手机扫码或输入网址就能传。

> 灵感来自当贝桌面的「文件快传」，但这是一个独立实现：没有反编译、没有借用原版代码，
> 服务端、前端页面、二维码编码器都是本仓库自己的代码，零第三方依赖。

![界面](docs/ui-v11.jpg)

## 特性

- **扫码即传**：电视端自己生成二维码（自写 QR 编码器），手机扫一下直接进上传页
- **断点续传**：网络中断后自动重试 3 次；不行就点一下继续，关掉页面重选同一个文件也能接着传
- **实时进度**：手机端每个文件独立进度条 + 速度，电视端同步显示「已收 / 总大小」
- **电视上直接打开**：收到的文件列表可以用遥控器选，APK 直接调起安装器，图片/视频用系统应用打开
- **兼容老盒子**：minSdk 19，Android 4.4 的 Dalvik 也能跑；纯 Java，无 native 库
- **极小体积**：APK 约 41 KB，无任何第三方依赖

## 快速开始

1. 下载 `FastDrop-v1.1-tv.apk`，拷到电视/盒子安装（需要允许「未知来源」）
2. 打开「文件快传」，屏幕显示 `http://192.168.x.x:8080` 和二维码
3. 手机连同一个 WiFi，扫码或浏览器打开该网址
4. 选文件（支持多选、拖拽），传完就在电视的 `Download/FastDrop` 里

电视端用遥控器：上下选文件，确定键打开/安装。

## 自己构建

不需要 Android Studio，也不需要 Gradle。依赖只有 Ubuntu 仓库里的几个包：

```bash
sudo apt-get install -y openjdk-17-jdk-headless aapt apksigner zipalign dalvik-exchange android-sdk-platform-23
./build.sh
# 产物：out/FastDrop.apk
```

`build.sh` 会自己生成图标、编译资源、打 dex、对齐、用本地 keystore 签名（首次运行会生成
`keystore/fastdrop.jks`，密码 `fastdrop`，**只适合自用，不要提交到仓库**）。

## 目录结构

```
AndroidManifest.xml        清单：minSdk 19 / targetSdk 23，带 LEANBACK 电视入口
build.sh                   构建脚本（javac → dx → aapt → zipalign → apksigner）
gen-icons.py               用纯 Python 生成图标 PNG
src/com/dsh/fastdrop/
  HttpCore.java            手写 HTTP/1.1 服务端（Socket + 线程池）
  MultipartReader.java     multipart/form-data 流式解析（兜底上传方式）
  UploadRouter.java        路由：页面、探测、上传、状态
  Status.java              传输状态（给界面轮询）
  QrCode.java              二维码编码器（字节模式 / ECC M / 版本 1-10）
  MainActivity.java        电视端界面（二维码 + 文件列表 + 进度）
  FastDropService.java     前台服务，退到桌面也不断线
  Lan.java                 局域网 IPv4 地址枚举
assets/index.html          手机端上传页（ES5 + XHR，无框架）
test/                      桌面端测试：HTTP 行为、二维码矩阵比对
```

## 实现要点

**不用 WebView。** 网页跑在手机浏览器里，电视端只负责显示地址和二维码。这一条绕开了
Android 4.4 老盒子 WebView 又旧又可能被裁掉的最大坑。

**手写 HTTP 而不是用现成库。** 一是 4.4 上没有 `com.sun.net.httpserver`，二是要自己控制
读法才能做到「边收边写盘」：64 KB 缓冲流式落盘，20 MB 和 20 GB 的内存占用一样。

**上传协议是原始字节流**，不是 multipart：

```
POST /upload
X-File-Name: <urlencoded>
X-File-Size: 总字节数
X-File-Offset: 从第几字节开始
```

服务端按 `文件名+大小` 生成 `.parts/` 下的临时文件，偏移对不上就回 409 并告知实际偏移，
收满后改名为正式文件。这样手机端用 `Blob.slice` 就能断点续传。旧式 multipart 保留为兜底。

**二维码是自写的编码器。** 为了不引第三方库（zxing 在 4.4 上不保险），按 QR 规范实现了
字节模式、ECC M、版本 1-10、8 种掩码与罚分选优。正确性靠和 Python `qrcode` 库逐位比对：
8 组文本 × 各版本 × 8 种掩码，共 432 个矩阵完全一致（见 `test/qr_verify.py`）。

**targetSdk 23 的取舍。** 用 23 而不是更高，可以在 Android 11+ 上继续走 legacy 存储，
直接写 `Download/FastDrop` 而不必接 MediaStore；同时 4.4 到 Android 14 都能安装
（Android 15 起要求 targetSdk ≥ 24，届时需要抬到 26）。

## 兼容性

| 系统 | 状态 |
|---|---|
| Android 4.4 (API 19，Dalvik) | 支持，构建产物已验证可安装 |
| Android 5.1 ~ 13 | 支持 |
| Android 14 | 实测安装、运行、上传、打开文件均正常 |
| Android 15+ | 系统拒装 targetSdk 23，需要改 targetSdk |

## 已知限制

- 局域网内没有鉴权，同一网段的人都能上传。家里用没问题，别放在公共网络
- 断点续传按「文件名 + 大小」识别，同名同大小但内容变了会被当成续传
- 多网卡（网线 + WiFi）时二维码只用排序第一个地址
- 电视端的文件列表最多显示 40 个，按修改时间倒序
- 第一次在 Android 8+ 上从列表里装 APK，系统会要求允许「安装未知应用」

## 测试

```bash
# 服务端行为（上传页、中文名、断点、偏移冲突、路径穿越、chunked…）
./test/run.sh

# 二维码矩阵与参考实现逐位比对（需要 pip install qrcode）
./test/qr_run.sh
```

## 安全说明

这是给自家局域网用的小工具，默认不加密也不认证。不要在公共 WiFi 上开着不管，
传完建议按「退出」关掉服务。

## License

MIT
