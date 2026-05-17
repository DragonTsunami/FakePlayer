# FakePlayers

一个轻量级 Fabric Minecraft 模组，为服务器动态添加虚拟玩家（假人），提升服务器人气感知。

## 功能

- **动态假人数量** — 假人数量 = 真实玩家 × 2，自动跟随真实玩家数量变化
- **50 个固定假人** — 前 50 个假人使用固定名称池，随机抽取，不会全是陌生名字
- **不活跃玩家复用** — 超过 50 个假人时，自动使用 30 天以上未登录的真实玩家账号作为假人
- **延迟同步** — 玩家进出后等待固定 10 分钟再同步假人数量，避免被玩家看出规律
- **逐个进入** — 假人逐个上线，每个间隔随机 1-5 分钟或 6-10 分钟，模拟真人行为
- **回归玩家保护** — 被用作假人的不活跃玩家回归时，自动移除对应假人
- **无实体存在** — 假人仅存在于 TAB 列表和 UUID 映射中，不生成实体、不占生物上限、不被攻击
- **无 Mixin** — 纯 Fabric API 事件驱动，兼容性好
- **兼容 Arclight** — 支持混合端（Bukkit + Fabric）
- **兼容 ProtocolLib** — 使用 Netty EmbeddedChannel，不会产生冲突
- **兼容 Tab Was Taken** — 支持 Ping 显示

## 安装

1. 确保服务器运行 Minecraft 1.21.1，安装 Fabric Loader >= 0.18.2
2. 安装 [Fabric API](https://modrinth.com/mod/fabric-api)
3. 将 `fakeplayers-1.0.0.jar` 放入 `mods/` 目录
4. 启动服务器

## 技术细节

- Java 21
- Fabric Loom 1.7.x
- Mojang 官方映射
- 零 Mixin，使用 `ServerPlayConnectionEvents` 和 `ServerLifecycleEvents`
- 假人基于 `ServerPlayer` 子类，覆盖所有 tick/移动/伤害逻辑为空操作
- 使用 `EmbeddedChannel` 构建虚拟网络栈，插件可正常访问

## 许可证

MIT License — 详见 [LICENSE](LICENSE)
