## Gemini Direct v6.1.4 — 全量对抗审查 P1/P2 安全与稳定性加固

### 本次修复内容（源自 Claude 全量只读对抗审查终版核定）
- **设置页内置代理浏览器全面加固**：
  - 覆写 `SettingsActivity.onDestroy()` 主动释放内置 GitHub 浏览器与节点测速弹窗，彻底消除屏幕旋转/销毁导致的 `WindowLeaked` 与 `WebView` 泄漏；
  - 补齐 Android 5.0–6.0（API 21–23）`shouldOverrideUrlLoading` 兼容重载，统一校验初始 `url` 与 `UpdateChecker` 的 `html_url` 白名单及 JSON `null` 边界；拦截非主帧 `iframe` 静默外跳；
  - 覆写 `onRenderProcessGone()`，内置页面渲染异常时优雅关闭弹窗而不拖垮宿主进程；回调改用 `WeakReference(dialog)` 消除强引用泄漏。
- **更新包下载期间退出主页不再误杀内置代理**：
  - 修复在后台下载更新包期间返回主页双击退出、销毁 `MainActivity` 或离线弹窗退应用时提前杀掉 `libmihomo.so` 导致下载断流的问题（下载完成后由 `UpdateChecker` 自动 15 秒空闲回收）。
- **底层边界细节收口**：
  - `EmbeddedProxyManager` 启动失败时同代际安全清理临时 `active.yaml`（绝不误删新一代配置）；
  - `WebViewPrewarmer` 预上传拷贝改用带取消检查与分类型字节上限的流式拷贝，清理早退脏条目与失败临时文件；
  - `ShareHandler` 在 `ACTION_SEND_MULTIPLE` 时反向清理旧单文件分享状态，后台拷贝/编码线程统一设为守护线程，删除 `ShareRelayActivity` 残留死代码。

---

### 安装与校验
- 直接在 App 内 **`设置 → 检查更新`** 一键升级，或手动下载下方 **`Gemini-v6.1.4.apk`** 覆盖安装（登录态与代理配置完整保留）。

| 文件名 | SHA-256 |
| :--- | :--- |
| `Gemini-v6.1.4.apk` | `1f8c24d617c6c64f5c1d41ecebef8a8213d4501bd3d849013b254cfb2135573e` |
