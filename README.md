# SamThings

SamThings 是面向三星 Galaxy Z Flip 系列的 LSPosed 模块。设置界面采用 One UI 风格，支持中文和英文。

## 功能

- 在不同息屏显示模式下启用外屏壁纸，并保留三星原有的壁纸压暗行为。
- 外屏壁纸周期性短暂变黑，可调整间隔，也可单独保持壁纸原亮度。
- 内外屏同时点亮且有媒体播放时，在外屏显示三星媒体控件。
- 选择应用并在外屏打开，退出应用后关闭外屏。
- 双屏使用时可关闭外屏触控。
- 快捷打开 ServiceMode、三星健康监测器，或重启 SystemUI 与息屏提醒。

## 兼容性

| 设备 | 系统基线 | 验证情况 |
| --- | --- | --- |
| Galaxy Z Flip5（SM-F731N） | Android 17 / One UI 9.0 / AOD 8.9.67.3 | 实机验证 |
| Galaxy Z Flip7（SM-F766 系列） | Android 16 / One UI 8.0 / AOD 8.9.35.63 | 实机验证 |
| 国行 Galaxy Z Flip5（SM-F7310） | Android 16 / One UI 8.5 / AOD 8.9.35.63 | 根据系统 APK 静态分析适配，尚无实机验证 |

One UI 8.5 的 AOD 窗口控制器会在运行时按字段和方法结构识别，避免依赖该版本的混淆方法名。三星更新仍可能改变内部实现。

LSPosed 作用域需要包含：

- `com.android.systemui`
- `com.samsung.android.app.aodservice`

外屏应用启动、关闭外屏触控及重启系统组件需要授予模块超级用户权限。外屏应用显示效果也取决于应用自身对副屏的支持。

## 安装

1. 安装 APK 并在 LSPosed 中启用 SamThings。
2. 将 SystemUI 和息屏提醒加入作用域。
3. 重启 SystemUI 与息屏提醒。
4. 在三星 AOD 设置中启用“在外屏上显示壁纸”。

## GitHub Actions 构建

`.github/workflows/build.yml` 会在 push、Pull Request 和手动运行时构建 APK，并将 `SamThings.apk` 保存为 14 天有效的 Actions Artifact。推送 `v` 开头的版本标签（例如 `v1.2.3`）时，构建成功后还会自动创建对应的 GitHub Release 并附上 APK；重新运行同一标签的工作流会替换 Release 中的 APK。工作流使用 JDK 17、Android SDK 34、Build Tools 34 和 libxposed API 102。

没有签名 Secrets 时，工作流生成临时自签名证书。Fork 仓库无法读取上游 Secrets，因此也会使用临时证书构建。临时证书签名的 APK 适合测试，不能保证后续不同证书签名的版本可直接覆盖安装。

### 配置持久签名密钥

先在本机生成发布 keystore，并妥善备份。不要将 keystore、密码或 Base64 内容提交到 GitHub 仓库。

```bash
keytool -genkeypair -v -keystore release.jks -alias samthings \
  -keyalg RSA -keysize 2048 -validity 10000
base64 -w 0 release.jks
```

Windows PowerShell 可用以下命令生成 Base64 文本：

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes(".\release.jks"))
```

在 GitHub 仓库打开 **Settings → Secrets and variables → Actions → New repository secret**，创建以下四个 **Repository secrets**：

| Secret 名称 | 值 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | `release.jks` 文件的 Base64 文本 |
| `ANDROID_KEYSTORE_PASSWORD` | keystore 密码 |
| `ANDROID_KEY_PASSWORD` | `samthings` 别名对应的密钥密码 |
| `ANDROID_KEY_ALIAS` | `samthings` |

这些值应添加为 **Secrets**，不要添加为公开的 Variables。配置完成后，仓库中的 push 和手动工作流会使用该持久密钥签名。若更换 keystore，已安装 APK 可能无法直接升级。

## 本地构建

Linux / WSL：

```bash
bash build.sh
```

Windows：

```bat
build.bat
```

本地构建需要 JDK 17、Android SDK 34、Build Tools 34、libxposed API 102 和签名 keystore。将这些本地依赖放在 `tools/` 下。Linux 脚本默认使用 `tools/keystore.jks`，密码和别名可通过 `KEYSTORE_PASSWORD`、`KEY_PASSWORD`、`KEY_ALIAS` 环境变量设置。APK 输出到 `build/SamThings.apk`。

## 上传源码

仓库应包含 `.github/`、`module/`、`build.sh`、`build.bat`、`README.md` 和 `.gitignore`。`AGENTS.md` 可按需提交。

不要上传三星 APK、`ZFlip7/` 或 `Zflip5OneUI8.5/` 里的固件文件、反编译结果、设备截图和日志、本地工具链或签名密钥。
