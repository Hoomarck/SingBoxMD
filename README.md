<div align="center">

# SingboxMD

**基于 Material 3 Expressive 设计的原生轻量级 Android sing-box 客户端**

<br />

[![Latest Release](https://img.shields.io/github/v/release/Hoomarck/SingBoxMD?style=flat-square&label=release&color=238636)](https://github.com/Hoomarck/SingBoxMD/releases/latest)
[![Android](https://img.shields.io/badge/Android-10%2B%20(API%2029%2B)-3DDC84?style=flat-square&logo=android&logoColor=white)](#-下载与安装)
[![Kotlin / Jetpack Compose](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#)
[![License](https://img.shields.io/badge/License-MPL--2.0-238636?style=flat-square)](LICENSE)

<br />

<a href="https://github.com/Hoomarck/SingBoxMD/releases/latest">
  <img src="https://img.shields.io/badge/%F0%9F%93%A5%20%E4%B8%8B%E8%BD%BD%E6%9C%80%E6%96%B0%E7%89%88%E6%9C%AC-Releases-238636?style=for-the-badge" alt="Download latest release" />
</a>

**[📥 下载最新版本 (Releases)](https://github.com/Hoomarck/SingBoxMD/releases/latest)**

</div>

---

## ✨ 功能亮点

- 🎨 **原生 Material 3 Expressive 外观**　支持 Android 12+ Monet 动态取色、多套预设与自定义 RGB 主题色板，支持浅色 / 深色 / 跟随系统，以及简体中文 / 繁體中文 / English 原地无闪烁切换。
- ⚡ **内置核心与便捷控制**　内置官方 `libbox`（sing-box 1.14）内核，提供系统快捷设置磁贴（QS Tile）、实时网速与流量波浪进度条、出口 IP 与连通性检测。
- 📦 **订阅、Mixin 与分应用代理**　支持远程链接、剪贴板、二维码扫描与本地文件导入，支持前置 / 后置 Mixin 配置拓展、规则集管理及分应用代理（白名单 / 黑名单）。
- 💾 **本地与 WebDAV 备份同步（与 Windows 端配置通用）**　与桌面端项目 **[SingBoxWinUI](https://github.com/Hoomarck/SingBoxWinUI)** 共用配置与 WebDAV 备份格式，订阅、Mixin 与核心配置可在 Windows 与 Android 设备之间无缝同步与互导。

---

## 📦 下载与安装

> 💡 **首次安装推荐**
> 绝大多数现代 Android 手机请直接下载 **`SingboxMD-v1.0.0-arm64-v8a.apk`**（体积更小，内置 `libbox` 核心，安装即可使用）。如使用较老的 32 位设备、x86 设备或模拟器，请下载 `universal` 全架构版本。

| 版本 | 适合谁 | 文件名 |
| :--- | :--- | :--- |
| **arm64-v8a**（推荐） | 绝大多数现代 64 位 Android 手机 | `SingboxMD-v1.0.0-arm64-v8a.apk` |
| **universal**（全架构） | 32 位 ARM / x86 / 模拟器等设备 | `SingboxMD-v1.0.0-universal.apk` |

---

## 🚀 三步快速上手

1. **安装并运行**　下载对应架构的 APK 安装，然后打开 **SingboxMD**。
2. **导入订阅**　进入「订阅」页，通过远程链接、剪贴板、扫码或本地文件导入配置；如果你已有 **[SingBoxWinUI](https://github.com/Hoomarck/SingBoxWinUI)** 备份，也可以在「设置 → WebDAV 与本地备份」中一键恢复。
3. **一键连接**　回到「概览」页，点击右下角启动按钮并授予系统 VPN 权限即可连接。

> 系统要求：Android 10（API 29）及以上。覆盖升级会完整保留已有订阅、Mixin 与本地设置。

---

## 🔗 兄弟项目（配置通用）

- **[SingBoxWinUI](https://github.com/Hoomarck/SingBoxWinUI)**　基于 Windows 11 Fluent Design 与云母（Mica）材质的原生轻量级 sing-box 客户端。SingboxMD 与 SingBoxWinUI 配置通用，支持通过本地备份包或 WebDAV 在双端同步订阅、Mixin 与通用设置。

---

## 📄 声明

本项目是 [sing-box](https://github.com/SagerNet/sing-box) 的**第三方图形前端**，与 sing-box / SagerNet 官方无隶属关系。

本仓库**不提供、不内置、不推荐**任何代理节点、订阅服务或配置数据 —— 请使用你自己的订阅。使用者需自行遵守所在国家或地区的法律法规。
