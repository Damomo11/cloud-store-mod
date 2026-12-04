# 原地补货实机回归

`StationaryRefillRegression.run(Path outputDirectory)` 用现有的客户端测试入口调用，要求完整 0.10.4、已选中投影、玩家在绑定乐魂驾驶位、自动搭建已暂停。使用对应原生模块及客户端依赖编译；本类不随正式模组加载。

测试会实际下鞍、站稳和重新骑乘。补货完成状态由测试夹具提供，不提交云仓订单，不伪造收货回执；恢复打印的同一客户端 tick 内立即暂停。

输出 `stationary-refill-regression.json`，通过条件：

- 冷恢复核算保留补货坐标和施工层。
- 坐标相差一格时拒绝继续补货。
- 下鞍到重新上鞍期间乐魂位移不超过 0.2 格。
- 补货后保留工位列表、索引、高度和层号，没有飞行目标。
- 服务端已确认驾驶位，且施工目标范围内的实际方块状态未改变。

真实订单交付另行核对施工日志中的 `supply_anchor`、背顶站姿采样、订单结清及 `supply_same_stop_resumed`；测试夹具通过不代表已验证真实交付。

## 绕障高度回归

`GhastDetourArrivalRegression` 要求完整 0.10.5、自动搭建暂停、玩家位于绑定乐魂驾驶位，且乐魂当前朝向与下一工位方向相反。它复现距绕障高度 0.272165 格的停稳状态，只执行一步控制器，验证转向水平目标而没有请求前进，然后在同一客户端 tick 内暂停并恢复视角。输出 `detour-arrival-regression.json`。实际飞行到下一工位还需从随后施工日志确认。

`GhastPrinterThreadRegression` 要求完整 0.10.6 及以上、施工运行中。它在实际连接的 Netty 事件线程上连续调用建造许可及已安装的打印器入口共 20,000 次，核对结果与主线程已发布的许可一致；应分别在打印和补货阶段执行。它不修改世界、输入、订单或控制器状态，输出 `printer-thread-regression-<阶段>.json`。原始回归依据是 2026-12-04 01:43:56 的掉线栈：Netty → EMT 收包计时 → 建造许可 → 乐魂实体查询 → `ConcurrentModificationException`。

`GhastSupplyCheckpointRegression` 在完整 0.10.8 及以上、两座工程之间调用。只创建独立补货对象，验证失败回执、无实收次数和旧断点兼容，拒绝负数、超界、溢出与小数次数，以及无效回执类型。不会接入控制器、调用补货 tick、提交订单或操作背包；输出 `supply-checkpoint-regression.json`。

`NativePrinterProtocolRegression` 在完整 0.10.18 及以上、已进入世界且施工与打印均暂停时登记。先在同一客户端调用内临时选择 V3 并恢复原设置，验证自动施工之外的手动打印编码保持不变；随后等待正常开启连续施工，通过实际已变换的打印器入口验证四个朝向的梯子回退，以及八种楼梯、三种原木轴向和三种台阶状态仍使用 V3。它只计算编码，不移动、放置、操作背包或提交订单，输出 `native-printer-protocol-regression.json`。正服实际摆放是否成功还需核对服务器方块回包。

`NativePrinterFallbackRegression` 在完整 0.10.19 及以上登记，等待真实施工从服务器回包识别出梯子以外的失败位置。只读验证该格不再使用编码、相同方块状态在其他坐标仍正常编码，并在移动阶段核对该格离开打印候选；输出 `native-printer-fallback-regression.json`。它不制造失败、不移动或放置、不操作背包或提交订单。
