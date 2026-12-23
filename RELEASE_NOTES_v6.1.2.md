## Gemini Direct v6.1.2 — 根治同一条提问被发送两次的 Bug

### 本次修复内容
- **根治偶发同一条提问被重复发送两次（生成两条相似新对话）的三重根因**：
  1. **修复小组件发送无防重入锁**：在 `QuickAskOverlayActivity.submitToGemini()` 增加单次提交硬锁并立即禁用发送按钮，杜绝双击发送或部分输入法同时触发 `IME_ACTION_SEND` + `KEYCODE_ENTER` 导致连发两条 Intent；
  2. **拦截 Android 多任务（Recents）重放历史提问**：当从桌面小组件冷启动 Gemini 后，系统会在多任务栈中保存初始 `ACTION_QUICK_ASK` Intent；现在在 `MainActivity.consumeQuickAskIntent()` 显式过滤 `FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY`，并为每次小组件发送生成唯一 `EXTRA_SUBMIT_ID` 持久化去重（跨进程重启不重放）；
  3. **3 秒同内容防抖 + JS 单次点击锁**：在 `MainActivity` 侧补充 3 秒同内容指纹去重，在 `gemini_ui_fixes.js` 的 `scheduleAutoSend` 中增加 `sendClicked` 单次点击守卫，三重闭环彻底杜绝重复发送。

---

### 安装与校验
- 直接在 App 内 **`设置 → 检查更新`** 一键升级，或手动下载下方 **`Gemini-v6.1.2.apk`** 覆盖安装（登录态与代理配置完整保留）。

| 文件名 | SHA-256 |
| :--- | :--- |
| `Gemini-v6.1.2.apk` | `169d204c0970bd2287e2c36f42715036c7246b0fcb6e969fda1a1d98b1cbc58e` |
