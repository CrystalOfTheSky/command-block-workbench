# Command Block Workbench · 命令方块查找与替换

适用于 Minecraft Java 版 1.21.11 的 Fabric 模组。在世界中框选或逐个选中命令方块，预览文本替换、勾选目标并批量保存，也可撤销上次替换。

A Fabric mod for Minecraft Java Edition 1.21.11. Select command blocks, preview literal find-and-replace results, apply the checked changes, and undo the last batch. The interface supports English and Simplified Chinese.

[发布版本 / Releases](https://github.com/CrystalOfTheSky/command-block-workbench/releases) · [更新记录 / Changelog](CHANGELOG.md) · [反馈问题 / Issues](https://github.com/CrystalOfTheSky/command-block-workbench/issues)

## 安装

1. 在启动器中安装 Minecraft 1.21.11 对应的 Fabric Loader 0.18.4 或更高版本，使用 Java 21。
2. 将 Fabric API 0.141.2 或更高的 1.21.11 版本和 `command-block-workbench-1.2.0.jar` 放入该实例的 `mods` 文件夹。升级时，先移出旧版模组 JAR。
3. 启动 Fabric 1.21.11 实例。

macOS 官方启动器默认使用 `~/Library/Application Support/minecraft/mods`。如果启动器给 1.21.11 实例单独设置了游戏目录，请使用该实例自己的 `mods` 文件夹。

单人存档装一份即可。专用服务器和所有连接的客户端都需安装同一版本的模组，并安装 Fabric API。

## 使用

1. 用具备原版命令方块编辑权限的玩家进入创造模式。单人世界启用作弊，专用服务器为该玩家授予至少 2 级管理员权限。
2. 在创造物品栏的「工具与实用物品」找到**命令方块选区工具**，或输入：

   ```mcfunction
   /give @s commandworkbench:selection_tool
   ```

3. 主手持有工具，潜行＋右键打开面板，对着方块或空处都可以。点击「模式」按钮切换选区模式，再关闭面板到世界里选点。
   - **长方体模式**默认启用。左键方块设角点一，右键设角点二。两个角可以按任意顺序设置，也可以落在同一格。
   - **自由选区模式**下，右键方块选中，左键方块取消选中。可以逐个选择相隔很远的方块，面板会显示选中数量。两种模式下左键都不会破坏方块。
4. 点击面板上的「取消选区」可清空当前模式的选区和预览。两个模式各自保留所选的角点或方块，切换回来可以继续使用。
5. 输入查找内容和替换内容，点「查找并预览」。替换框留空会删除命中的文字。匹配区分大小写，同一条命令内的多处匹配会一起替换。
6. 点击每行左侧可取消勾选本次替换目标，点击命令文本可查看并复制完整的替换前后文本。点「替换勾选项」保存，或点「撤销上次替换」恢复。

### 指令剪贴板扳手

在创造物品栏的「工具与实用物品」找到橙金色的**指令剪贴板扳手**，或运行 `/give @s commandworkbench:clipboard_tool`。

1. 主手拿着剪贴板扳手，左键命令方块复制指令。
2. 右键另一个命令方块粘贴并替换其指令。目标不必与源方块相邻。
3. 潜行＋右键方块或空处打开剪贴板面板。在多行编辑器中修改指令，再点「保存修改」。
4. 面板列出最近 8 条历史记录。选中一条记录可查看和修改其内容，点「恢复记录」可将它设为当前指令。「取消复制」会清除当前指令并保留历史记录。
5. 在目标方块附近打开面板，点「撤销粘贴」可恢复上一次粘贴前的指令。撤销前会检查目标是否仍保留刚粘贴的指令。

剪贴板按玩家保存。断开连接或重启服务器后会清除当前指令、历史记录和撤销记录。

每次预览扫描选区内已加载的普通、循环和连锁命令方块。面板会提示跳过的未加载区块数量。长方体选区最多覆盖 1,024 个区块。自由选区可以持续添加零散方块，每次预览仍最多显示 2,048 个命中方块或 240,000 个前后文本字符。单条命令上限是 32,500 个字符。

提交或撤销前，服务端会核对所有目标的当前文本。如果发现冲突或目标所在区块已卸载，面板会提示坐标，整批操作停止。撤销记录保留到本次连接结束，只能在原维度撤销。

## 从源码构建

用 Java 21 在项目目录执行 `./gradlew build`，Windows 用 `gradlew.bat build`。构建产物位于 `build/libs/`。

## English quick start

Install Java 21, Fabric Loader 0.18.4 or newer for Minecraft 1.21.11, and Fabric API 0.141.2 or newer for 1.21.11. Put the release JAR and Fabric API in the instance's `mods` folder. For multiplayer, install the same mod version on the dedicated server and all connecting clients.

In Creative mode with command-block editing permissions, run `/give @s commandworkbench:selection_tool` for batch find-and-replace or `/give @s commandworkbench:clipboard_tool` to copy and paste individual command-block commands. The orange clipboard wrench copies with left-click, pastes with right-click, and opens its editable multiline clipboard and history with sneak-right-click.
