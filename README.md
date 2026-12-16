# Configuration Map Groups (prototype) for Open Integration Engine

This plugin adds a **Config Map Groups** tab under Settings. It shows the configuration map in groups, similar to channel groups.

The tab is available in two places:

- In the Swing Administrator.
- In the OIE web administrator, when the [Web Support](https://github.com/gibson9583/oie-web-support-plugin) extension (1.4.0 or later) is installed. The web tab is under Manage > Settings.

Both tabs read and write the same stored groups, so you can use either one.

## Swing Administrator

- Use **New**, **Rename**, **Delete**, **Up** and **Down** to manage groups. The same actions are also in the task pane.
- To move entries to another group, drag them onto a group, pick a group in the **Group** column, or select entries and click **Move...**.
- **All entries** shows every key. **(Ungrouped)** shows keys that are not in a group yet, such as keys added in the built-in Configuration Map tab.
- **Export Group** saves the entries of the selected group as a group file (`.cmgroup`). It works for a group, for (Ungrouped) and for All entries. It contains what the tab shows, including changes you haven't saved yet. The file is UTF-8 text in `.properties` style, with a header that names the group and an `include = Configuration Map Groups export. ...` line. The built-in **Import Map** refuses that line, so a group file can't replace the whole configuration map by accident. (In the web administrator, Import Map asks you to select the "included file"; click Cancel.)
- **Import into Group** reads a `.cmgroup` file, or any `.properties` file such as one from the built-in Export Map or an older version of this plugin, and merges it into one group. You pick the target group. If the file was made by Export Group, its group is preselected, and it is created when it doesn't exist yet. Keys that are new are added to the group. Keys that already exist get the value and comment from the file and move into the group. Entries that aren't in the file are left alone. Nothing is stored until you click **Save**.
- You can filter by key or comment, and show or hide values. Values can be edited the same way as in the built-in tab.

Groups only change how keys are shown. Keys stay flat, so `$cfg('key')`, `configurationMap.get('key')` and `${key}` keep working as before. Deleting a group keeps its entries; they become ungrouped.

## Web administrator

The web tab works the same way as the Swing tab:

- On the left you have All entries, (Ungrouped) and your groups. Each group has buttons to move it up or down, rename it and delete it, and there is a **New group** button.
- To move entries to another group, drag the rows onto a group, choose a group in the Group column, or tick the rows and use **Move selected to...**.
- Use **Refresh**, **Save**, **New Group**, **Import Into Group** and **Export Group** in the task pane. Each group also has its own import (⇧) and export (⇩) buttons, and the entries toolbar has **Import** and **Export** buttons. Import and export work the same as in the Swing tab. Refresh asks before it throws away unsaved changes.

The web half is the `webadmin/` folder inside the extension zip. Web Support serves it from the engine, so there is nothing to install in the web administrator itself. After you install or update the extension, restart OIE and reload the browser.

## How it stores data

- The configuration map is saved through the normal API (`PUT /api/server/configurationMap`), the same way the built-in tab saves it.
- The group layout is saved as this plugin's properties (`PUT /api/extensions/Configuration Map Groups/properties`), as two JSON values: the list of groups and a key-to-group map. Assignments for keys that no longer exist are dropped when you save.
- Before it saves, the tab checks whether the map changed on the server since you loaded it, for example in the built-in tab or by another user. If it did, the tab asks before it overwrites those changes.

## Install

1. In the Administrator, go to **Extensions** > **Install Extension** and choose `configmapgroups-0.2.7.zip`.
2. Restart the OIE server, then log in to the Administrator again.

The plugin is marked compatible with OIE 4.6.0, 4.6.1, 4.7.0 and 4.7.1 (the `mirthVersion` entry in `plugin.xml`). OIE only loads a plugin whose list contains its exact version, so add other versions there if you need them.

The client jar is not signed. If your Administrator launcher refuses unsigned extension jars, sign `configmapgroups-client.jar` with your own certificate. `build.sh` has a commented-out `jarsigner` line for this.

## Build from source

You need JDK 17 or newer and an installed OIE (the folder that contains `server-lib` and `client-lib`):

```
./build.sh /opt/oie
```

The zip is written to `build/configmapgroups-0.2.7.zip`.

The web tab is plain JavaScript and needs no npm packages. Its source is in `web-src/`. The web administrator loads a plugin as one file, so `tools/build-web.mjs` combines the source into `webadmin/web/plugin.js`, and that built file is committed. After you edit `web-src/`, rebuild it with Node 18 or newer:

```
node tools/build-web.mjs
```

To run the checks:

```
./test.sh /opt/oie                  # stored group layout (Java)
node test/web/layout.test.mjs       # web tab helpers and a render check
```

## License

Mozilla Public License 2.0, see `LICENSE`.

## Role-Based Access Control

With the [Role-Based Access Control](https://github.com/diridium-com/role-based-access-control) plugin installed, the role editor shows a **Configuration Map Groups** section with two permissions:

- **View Config Map Groups**: shows the Config Map Groups tab, its Refresh task and Export Group.
- **Save Config Map Groups**: New, Rename and Delete Group, moving and importing entries, editing, and Save.

The tab reads and writes the configuration map itself, so a role also needs the engine's **View Configuration Map** to see entries and **Edit Configuration Map** to change them. Without Save Config Map Groups or Edit Configuration Map, the tab is read-only in both the Swing and the web administrator. The server enforces the same permissions. The permissions are registered when the engine starts, so restart it after installing or updating this plugin.

## Known limits

- The built-in Configuration Map tab can't be replaced or hidden by a plugin, so both tabs exist side by side. The built-in Import Map and Export Map buttons still work on the whole map and don't know about groups. Use Import into Group and Export Group in this tab for group files.
- Saving replaces the whole map, the same as in the built-in tab. The check for changes made elsewhere lowers the risk, but it doesn't lock the map.
- Groups are one level deep. There are no nested groups.
