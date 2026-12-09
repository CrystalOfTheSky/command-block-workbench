*:The whole project is done by vibe coding (GPT-6.2 Sol).

# Command Block Workbench

A Fabric mod for Minecraft Java Edition 1.21.11. Select command blocks, preview literal find-and-replace results, apply checked changes, and undo the last batch. The mod also includes a command clipboard wrench for copying and pasting commands between command blocks. The interface supports English and Simplified Chinese.

[Releases](https://github.com/CrystalOfTheSky/command-block-workbench/releases) · [Changelog](CHANGELOG.md) · [Issues](https://github.com/CrystalOfTheSky/command-block-workbench/issues)

## Installation

1. Install Fabric Loader 0.18.4 or newer for Minecraft 1.21.11 and use Java 21.
2. Put Fabric API 0.141.2 or newer for Minecraft 1.21.11 and `command-block-workbench-1.2.0.jar` in the instance's `mods` folder. Remove older versions of this mod before upgrading.
3. Launch the Fabric 1.21.11 profile.

The default Minecraft Launcher game directory on macOS is `~/Library/Application Support/minecraft`, with mods in its `mods` subfolder. If your launcher uses a separate game directory for the 1.21.11 instance, use that instance's `mods` folder.

A singleplayer world needs one installation. Multiplayer requires the same mod version and Fabric API on the dedicated server and every client that uses the mod.

## Command Block Selection Tool

The selection tool is in the Creative inventory's Tools and Utilities tab. You can also obtain it with:

```mcfunction
/give @s commandworkbench:selection_tool
```

Hold the tool in your main hand and sneak-right-click a block or empty space to open the workbench. Use the mode button to switch selection modes, then close the panel to select blocks in the world.

- **Cuboid mode** is enabled by default. Left-click a block to set corner 1 and right-click a block to set corner 2. Set the corners in either order. They can also point to the same block.
- **Free selection mode** lets you select blocks independently. Right-click to select a block and left-click to deselect it. The selected blocks can be anywhere in the world, and the panel shows the selection count. Left-clicking with the tool does not break blocks in either mode.
- **Clear Selection** clears the selection and preview for the active mode. Cuboid and free selections are stored separately, so you can switch back to a previous selection.

Enter the find and replacement text, then choose **Preview**. Leaving the replacement field blank deletes each match. Matching is literal and case-sensitive, and every occurrence in each command is replaced. In the result list, click the checkbox to exclude a command block from this batch. Click a command to inspect and copy its full before and after text. Choose **Replace selected** to apply the checked rows or **Undo last batch** to restore the previous commands.

## Command Clipboard Wrench

The orange clipboard wrench is in the Creative inventory's Tools and Utilities tab. You can also obtain it with:

```mcfunction
/give @s commandworkbench:clipboard_tool
```

1. Hold the wrench in your main hand and left-click a command block to copy its command.
2. Right-click another command block to replace its command with the copied text. The target can be far from the source.
3. Sneak-right-click a block or empty space to open the clipboard panel. Edit the command in the multiline editor and choose **Save changes**.
4. The panel keeps the most recent eight history entries. Select an entry to inspect or edit it, or choose **Restore entry** to make it the current clipboard text. **Clear clipboard** clears the current text and preserves history.
5. Open the panel near the target block and choose **Undo paste** to restore the command from before the last paste. The mod checks that the target still contains the pasted text before undoing it.

Clipboard data is stored per player for the current connection. The current command, history, and undo record are cleared when the player disconnects or the server restarts.

## Selection and Operation Limits

Preview scans only loaded chunks and reports how many unloaded chunks were skipped. A cuboid selection can cover at most 1,024 chunks. Free selection can include blocks across the world, but each preview is limited to 2,048 matching command blocks or 240,000 characters of before-and-after text. A single command is limited to 32,500 characters.

Before applying or undoing a batch replacement, the server checks every target's current block and command. If a target changed or its chunk is unloaded, the entire batch stops. Batch undo history is kept for the current player connection and can only be used in the original dimension.

Command block editing requires vanilla command block permissions. In singleplayer, enable cheats and use Creative mode. On a dedicated server, the player needs at least operator level 2.

## Build from Source

Use Java 21 and run `./gradlew build` from the project directory. On Windows, run `gradlew.bat build`. The release JAR is written to `build/libs/`.
