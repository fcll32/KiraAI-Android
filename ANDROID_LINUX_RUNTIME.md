# KiraAI 手机版运行指南

## v1.0.2（code 23）

首页默认使用 HUD。点状态条查看资源和组件操作，点右上角的切换入口可回到经典版。首次加载面板时，底栏上方显示进度，按返回键可以取消切换。

### 本机 QQ 桥接

1. 在首页选择本机安装，启动 [SnowLuma v2.4.3](https://github.com/xxynet/SnowLuma/releases/tag/v2.4.3)。首次安装会联网准备 Linux QQ、Xvfb、x11vnc 和 noVNC。
2. 打开「QQ 画面」，使用画面密码进入 noVNC。在 QQ 窗口中完成登录与验证。
3. 在菜单里查看「SnowLuma 初始密码」，打开底栏的 SnowLuma 面板。按上游提示确认协议和隐私政策，从进程列表接入 QQ。
4. 在 SnowLuma 账号连接设置中启用带访问令牌的 OneBot v11 WebSocket 服务。KiraAI 的 QQ 适配器使用相同地址与令牌，默认本机地址为 `ws://127.0.0.1:3001`。检查允许名单并测试消息收发。

旧版 NapCat 程序、配置和登录数据保留在原路径。SnowLuma 使用独立的 QQ 用户目录。升级前请先备份，完成登录后重新核对连接设置。

### 启动与恢复

用户手动停止运行后，重新开机或更新应用不会自动恢复已停止的组件。启动前会检查组件选择和运行状态，避免重复启动。

## 旧版记录

[查看 v1.0.1 的 NapCat 配置、路径与历史验收记录](https://github.com/fcll32/KiraAI-Android/blob/v1.0.1-code22/ANDROID_LINUX_RUNTIME.md)
