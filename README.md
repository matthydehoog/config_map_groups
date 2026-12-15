# Configuration Map Groups (prototype) for Open Integration Engine

This plugin adds a **Config Map Groups** tab under Settings. It shows the configuration map in groups, similar to channel groups.

- Use **New**, **Rename**, **Delete**, **Up** and **Down** to manage groups. The same actions are also in the task pane.
- To move entries to another group, drag them onto a group, pick a group in the **Group** column, or select entries and click **Move...**.
- **All entries** shows every key. **(Ungrouped)** shows keys that are not in a group yet, such as keys added in the built-in Configuration Map tab.
- You can filter by key or comment, and show or hide values. Values can be edited the same way as in the built-in tab.

Groups only change how keys are shown. Keys stay flat, so `$cfg('key')`, `configurationMap.get('key')` and `${key}` keep working as before. Deleting a group keeps its entries; they become ungrouped.

## How it stores data

- The configuration map is saved through the normal API (`PUT /api/server/configurationMap`), the same way the built-in tab saves it.
- The group layout is saved as this plugin's properties (`PUT /api/extensions/Configuration Map Groups/properties`), as two JSON values: the list of groups and a key-to-group map. Assignments for keys that no longer exist are dropped when you save.
- Before it saves, the tab checks whether the map changed on the server since you loaded it, for example in the built-in tab or by another user. If it did, the tab asks before it overwrites those changes.

## Install

1. In the Administrator, go to **Extensions** > **Install Extension** and choose `configmapgroups-0.1.0.zip`.
2. Restart the OIE server, then log in to the Administrator again.

The plugin is marked compatible with OIE 4.6.0, 4.6.1, 4.7.0 and 4.7.1 (the `mirthVersion` entry in `plugin.xml`). OIE only loads a plugin whose list contains its exact version, so add other versions there if you need them.

The client jar is not signed. If your Administrator launcher refuses unsigned extension jars, sign `configmapgroups-client.jar` with your own certificate. `build.sh` has a commented-out `jarsigner` line for this.

## Build from source

You need JDK 17 or newer and an installed OIE (the folder that contains `server-lib` and `client-lib`):

```
./build.sh /opt/oie
```

The zip is written to `build/configmapgroups-0.1.0.zip`.

To run the checks for the stored group layout:

```
./test.sh /opt/oie
```

## License

Mozilla Public License 2.0, see `LICENSE`.

## Known limits

- The built-in Configuration Map tab can't be replaced or hidden by a plugin, so both tabs exist side by side. Import and export of `.properties` files still happen in the built-in tab, and those files don't include groups.
- Saving replaces the whole map, the same as in the built-in tab. The check for changes made elsewhere lowers the risk, but it doesn't lock the map.
- Groups are one level deep. There are no nested groups.
