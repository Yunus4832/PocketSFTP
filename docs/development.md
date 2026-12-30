# 开发指南

## 构建

Linux 下使用 Bash、JDK 21、Android SDK Platform 36、Build Tools 36.1.0、curl、sha256sum、zip 和 unzip。默认 SDK 目录为 `~/Android/Sdk`，可用 `ANDROID_HOME` 和 `BUILD_TOOLS` 指定路径和版本。

```sh
./build.sh
adb -s DEVICE_SERIAL install -r build/PocketSFTP.apk
```

脚本直接调用 Android SDK 工具，无需 Gradle、Kotlin、Go 或 NDK。首次构建从 Maven Central 获取 [固定版本的 Java 依赖](../third_party/deps.sha256)，每次构建都检查 SHA-256。默认缓存目录为 `${XDG_CACHE_HOME:-$HOME/.cache}/pocketsftp/mina`，可通过 `MINA_CACHE` 修改。

APK 使用本地调试签名。保留 `build/debug.jks` 才能继续覆盖安装同一签名的旧版。第三方许可文本打包在 `assets/notices/`。

## 结构

- [Main](../android/Main.java) 管理目录选择、权限和共享界面。[Share](../android/Share.java) 维护前台服务，只监听 Wi-Fi 的私有 IPv4 地址，地址变化后停止共享。
- [SftpServer](../android/SftpServer.java) 用 Apache MINA SSHD 提供 SFTP，禁用转发。主机身份沿用旧版的 Ed25519 种子，Bouncy Castle 以独立实例处理 Ed25519。
- [VerifiedKeys](../android/VerifiedKeys.java) 仅在签名验证通过后发出请求。[Pairing](../android/Pairing.java) 处理确认、超时和按目录保存的授权。
- [SafProvider](../android/SafProvider.java) 将 Java NIO 路径映射到 [Tree](../android/Tree.java) 的文档树。目录查询和只读打开可并行执行，修改目录和打开写入文件时使用独占锁。混合读写通过复制的文件描述符共享偏移量。
- 为兼容 Yazi 26.9.1，服务仅声明 `posix-rename@openssh.com` 扩展。MINA 的默认扩展集合在测试中会导致 Yazi 停在初始化阶段。

## 目录读取

一次目录查询同时返回名称、类型、大小和修改时间。服务端把这些属性直接交给 MINA 生成目录列表，避免按文件逐项重新扫描父目录。每次目录响应的目标大小为 48 KiB。

- 普通文件的属性只在单次操作中复用。目录引用和属性最多保留 2 秒，最多缓存 256 个目录。
- 每次列目录仍向 Android 查询子项。打开文件和修改文件时从授权根目录重新解析路径。创建、删除和重命名会清除目录缓存。
- 性能对比请分别记录首次请求和连续访问的耗时，并注明网络、设备、文件数量和目录深度。

## 存储兼容性

应用通过 Android 存储访问框架（SAF）访问用户选择的目录。文件读写依赖可随机访问的文件描述符，尚未验证云盘等非本地文档提供方。

- 新建和改名会预检本地存储不支持的字符和 255 字节上限，再核对提供方返回的实际名称。如果改名或移动的结果不符，会尝试回滚。提供方拒绝回滚时需要手动核对目录。
- 新建后若无法验证名称，操作会报错。为防止误删提供方返回的其他文档，不自动删除未经确认的对象，可能留下空文件或目录。
- 同目录替换会先备份原文件，再将新文件改名。替换不具备原子性，意外中断后可检查目录里的隐藏文件 `.pocket-*.bak`。
- 跨目录移动要求目标不存在且文件名不变，还取决于文档提供方的支持。
- 支持设置文件长度和分块写入，不支持修改 Unix 权限、所有者和时间戳。部分客户端递归上传时可能出现 `setstat` 警告。
- 不支持断点续传。文件可能已预分配到完整长度，传输中断后应重新传输并校验内容。

主机运行 `./tests/run.sh` 可检查临时密码、文件名校验、改名回滚和读写通道，无需 Android SDK。真机验证参见[传输回归测试](../tests/README.md)。

## Java 格式

使用 clang-format 的 Google 预设，缩进 2 个空格，目标行宽 100 列，长字符串不自动拆分。方法或函数之间空一行，长方法内用空行分隔不同步骤，连续操作同一对象的语句放在一起。

在仓库根目录运行以下命令。构建无需安装 clang-format。

```sh
clang-format -i android/*.java tests/*.java
clang-format --dry-run --Werror android/*.java tests/*.java
```
