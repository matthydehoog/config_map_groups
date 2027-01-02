# Configuration Map Groups for Open Integration Engine

Configuration Map Groups adds a **Config Map Groups** tab under Settings in [Open Integration Engine](https://github.com/OpenIntegrationEngine/engine) (OIE). It shows the configuration map in groups, the same way channels are shown in channel groups.

![The Config Map Groups tab in the Administrator, showing all entries with their group](docs/images/swing-all-entries.png)

The tab is available in two places:

- In the Swing Administrator.
- In the OIE web administrator, when the [Web Support](https://github.com/gibson9583/oie-web-support-plugin) extension (1.4.0 or later) is installed. The web tab is under Manage > Settings.

Both tabs read and write the same stored groups, so you can use either one.

Groups only change how keys are shown. Keys stay flat, so `$cfg('key')`, `configurationMap.get('key')` and `${key}` keep working as before. Deleting a group keeps its entries; they become ungrouped.

## Features

- Create, rename, delete and reorder groups.
- Move entries by dragging them onto a group, by picking a group in the **Group** column, or with **Move...**.
- **All entries** shows every key. **(Ungrouped)** shows keys that are not in a group yet, such as keys added in the built-in Configuration Map tab.
- Filter by key or comment, and show or hide values. Values are edited the same way as in the built-in tab.
- **Where used** shows the channels, scripts, code templates and alerts that use an entry, see [Where an entry is used](#where-an-entry-is-used).
- **Rename key** gives an entry another key and shows every place that still uses the old one, see [Rename a key](#rename-a-key).
- **Missing / unused** checks the whole map: keys that are used but don't exist, and entries that nothing seems to use, see [Missing and unused entries](#missing-and-unused-entries).
- **History** shows who changed which entry and when, with the old value and a way to restore it, see [Change history](#change-history).
- Export one group to a `.cmgroup` file, or every group to its own file at once, and import a file into one group, without touching the rest of the map. A preview shows what an import will add or change before you apply it.
- Works with the [Role-Based Access Control](https://github.com/diridium-com/role-based-access-control) plugin, which can also hide the built-in Configuration Map tab so only Config Map Groups is left.
- Works with the configuration map stored in a file or in the database.

## Swing Administrator

Select a group on the left to see only its entries. With **Show values** off, values are masked.

![The Database group selected with values hidden](docs/images/swing-group-values-hidden.png)

- Use **New**, **Rename**, **Delete**, **Up** and **Down** to manage groups. The same actions are also in the task pane.
- **Import...**, **Export...** and **Export All...** are under the group list (see below).
- To move entries to another group, drag them onto a group, pick a group in the **Group** column, or select entries and click **Move...**.
- Nothing is stored until you click **Save**.

## Where an entry is used

Select one or more entries and click **Where used...** (or **Where Used** in the task pane). In the web administrator, tick the entries first. The dialog lists every place that uses them, with the location, the line number and the line itself:

![The Where Used dialog, listing the channels, scripts, code templates and alerts that use an entry](docs/images/swing-where-used.png)

If you select several entries, entries that were not found anywhere are listed too, marked **Not found**.

It searches what is saved on the server, deployed or not:

- Channels: connector settings, filters, transformers, response transformers, the deploy, undeploy, preprocessor and postprocessor scripts, and the channel settings such as an attachment script. Disabled parts are marked **(disabled)**.
- Code templates and global scripts.
- Alerts, and the mail settings under Settings > Server.

It finds `$cfg('key')`, `configurationMap.get('key')`, `$('key')`, `${key}`, `$key` and `${maps.get('key')}`. Before you remove an entry because it was not found, keep in mind:

- When the key isn't written in the lookup itself, the search follows variables, joined strings and helper functions. With `function isOn(key) { return $cfg(key) == 'true'; }`, a call `isOn('send_mail')` counts as a use of `send_mail`. This also works for helper functions in code templates.
- When only a part of the key is known, such as `$cfg('site_' + name)`, every entry that fits is marked **(possible: site_*)**.
- When nothing is known about the key, for example because it comes from the message, the dialog lists the `$cfg` or `configurationMap` lookup separately, so you can check it yourself. A `$(name)` lookup like that is not listed.
- `${key}` and `$('key')` also read other maps, such as the channel map. A place that uses them can mean a variable with the same name.
- A lookup in a comment counts as a use when the key is written in it.
- Scripts in files outside OIE, settings of other extensions, and entries used by other programs are not searched.

## Missing and unused entries

Click **Missing / unused...** (or **Missing / Unused** in the task pane) to check all entries at once. It searches the same places as Where Used, and compares them with the entries the tab shows, including changes you haven't saved yet.

![The Missing and Unused dialog in the Administrator, on the Possibly unused tab](docs/images/swing-missing-unused.png)

- **Missing**: keys that `$cfg` or `configurationMap` looks up, but that don't exist. A key such as `site_*` is for a lookup like `$cfg('site_' + name)`, when no entry fits it.
- **Possibly missing**: names in `${name}` and `$('name')` that are not an entry. These lookups also read other maps, so names that OIE sets itself, and names that a script, a Mapper step or a Channel Writer puts in another map, are left out. A name that is set in a way the check can't see, for example by another extension, can still be listed.
- **Possibly unused**: entries that were not found, or only in a comment, only in disabled parts, or only as a possible match such as `site_*`. The limits of [Where an entry is used](#where-an-entry-is-used) apply here too, so check before you remove an entry.
- **Check yourself**: lookups that get the key from other data, such as a message. They could read any entry.

Lookups in comments are not reported as missing. `$name` without brackets isn't either, because it is mostly plain text, such as `$ref` in JSON.

The web administrator shows the same lists below each other:

![The Missing and unused dialog in the web administrator](docs/images/web-missing-unused.png)

## Rename a key

Select one entry and click **Rename key...** (or **Rename Key** in the task pane). In the web administrator, tick the entry first. The entry keeps its value, comment and group.

![The Rename Key dialog, with the new key and the places that use the old one](docs/images/swing-rename-key.png)

- The dialog lists the places that use the old key, found the same way as in [Where an entry is used](#where-an-entry-is-used), with the same limits. They are **not** changed for you: after you click **Save**, they don't find the entry until you change the key there too.
- To see what is left to change, click **Missing / unused...**. Places that still use the old key are under Missing or Possibly missing. Places where a variable in another map has the same name, and comments, are not listed there.
- A key that already exists is refused, also when it differs only in upper and lower case, because the Administrator can't show two such keys.
- The dialog tells you when `${key}` can't read the new key, for example because it has a dot in it. `$cfg('key')` in a script can.
- If you rename an entry again before you save, the dialog still searches for the key that is on the server, because that is the one the channels use.

The web administrator has the same dialog:

![The Rename key dialog in the web administrator](docs/images/web-rename-key.png)

## Change history

Click **History...** (or **History** in the task pane) to see who changed which entry and when, with the old and the new value and comment. If one entry is selected, or ticked in the web administrator, the list starts filtered on its key. Clear the filter to see all changes.

![The History dialog in the Administrator](docs/images/swing-history.png)

To get an old value back, select the change and click **Restore old value** (**Restore** in the web administrator). This puts the value and comment from before that change in the tab. Nothing is stored until you click **Save**. An entry that was removed is added again, in the group it was in if that group still exists.

The history starts when you install version 1.7.0 or later. It sees every change of an entry's value or comment, no matter where it was made, but not always who made it:

| Changed by | User shown |
| --- | --- |
| This tab, the built-in Configuration Map tab, or another program that uses OIE's API | The user who was logged in |
| Restoring a server configuration (backup) | The user, with "(server restore)" |
| A script in a channel, or another extension | Unknown (script or extension) |
| Editing `configuration.properties`, or any other change while the server or this plugin was not running | Unknown (server was off) |

- For unknown users, the time is when the plugin noticed the change. On a running server it looks every 10 seconds. If a script changes an entry more than once in between, you see only the last value.
- OIE can change a value itself when it restarts with the map in a file: it drops spaces at the start and fills in `${other_key}`. That is listed as changed while the server was off.
- A renamed key is listed as one entry removed and one added. Changes to groups are not in the history.

The web administrator has the same dialog:

![The History dialog in the web administrator](docs/images/web-history.png)

### Old passwords in the history

Values can be passwords, so the history also holds old passwords.

- They are stored in OIE's database, encrypted with the server's own key (the one in `keystore.jks`). If you replace that key, older changes can't be read anymore, and the dialog says so.
- The dialog masks values unless **Show values** is on. With Role-Based Access Control, only roles with **View Config Map History** can open it.
- **Keep changes for** sets how long changes are kept: 30 days, 90 days, 1 year (the default) or no time limit. At most about 5,000 changes by known users and 1,000 by unknown ones are kept. **Don't keep history** deletes everything and turns the history off.
- **Delete history** removes all changes at once, for example before you uninstall the plugin. OIE's event log keeps a line that says who did it.
- The history is not part of a server backup.

OIE itself also writes the whole configuration map, with readable values, to its event log (**Events**) each time the map is saved. This plugin can't change that, and deleting the history doesn't remove those events.

## Export and import a group

**Export Group** saves the entries of the selected group as a group file (`.cmgroup`). It works for a group, for (Ungrouped) and for All entries, and contains what the tab shows, including changes you haven't saved yet. The file is UTF-8 text in `.properties` style, with a header that names the group.

**Export All Groups** saves every group that has entries to its own `.cmgroup` file, plus `configmap-ungrouped.cmgroup` for the ungrouped entries. In the Swing Administrator you pick a folder; it asks before it overwrites files that are already there. In the web administrator, Chrome and Edge let you pick a folder too; other browsers download one `configmap-groups.zip` with the files inside. Files are named `configmap-<group>.cmgroup`; when two group names give the same file name, the second gets `-2`. Each file names its group, so importing it puts the entries back in that group.

**Import into Group** reads a `.cmgroup` file, or any `.properties` file such as one from the built-in Export Map, and merges it into one group. If the file was made by Export Group, its group is preselected, and it is created when it doesn't exist yet.

![The Import into Group dialog, listing new, changed, moved and unchanged entries](docs/images/swing-import-into-group.png)

The dialog lists every entry in the file, with its current and new value and comment, and what the import does to it. Nothing changes until you click **Import**.

- The preview compares the file with what the tab shows, including changes you haven't saved yet. It is updated when you choose another group, because that decides which entries move.
- Values are masked unless **Show values** is on. The dialog starts with the setting of the tab. A blank value is shown as `(blank)`, also when values are masked.
- Entries that would not change are at the bottom, in grey. If nothing would change at all, Import leaves the tab as it is.

What an import does:

- Keys that are new are added to the group.
- Keys that already exist get the value and comment from the file and move into the group.
- Entries that aren't in the file are left alone.
- `include` lines are never followed: the dialog says how many it ignored. (The built-in Import Map does follow them, so a crafted `.properties` file could pull a file from your computer into the map.)
- Nothing is stored until you click **Save**.

A group file only holds part of the map, and the built-in **Import Map** replaces the whole map. To prevent that by accident, a group file contains an `include = Configuration Map Groups export. ...` line that the built-in Import Map can't resolve, so it refuses the file:

![The built-in Import Map refuses a .cmgroup file](docs/images/import-map-refuses-cmgroup.png)

In the web administrator, Import Map asks you to select the "included file" instead. Click Cancel.

## Web administrator

The web tab works the same way as the Swing tab:

![The Config Map Groups tab in the OIE web administrator](docs/images/web-admin-tab.png)

- On the left you have All entries, (Ungrouped) and your groups, one line each. The buttons in the Groups header add a group (**+**), and move up (▲), move down (▼), rename (✎) or delete (✕) the selected group. On a narrow window the groups move above the entries.
- To move entries to another group, drag the rows onto a group, choose a group in the Group column, or tick the rows and use **Move selected to...**.
- Use **Refresh**, **Save**, **New Group**, **Import Into Group**, **Export Group** and **Export All Groups** in the task pane. The Groups header has an export-all button (⤓), and the entries toolbar has **Import** and **Export** buttons for the selected group. Refresh asks before it throws away unsaved changes.
- **Import Into Group** shows the same preview as the Swing tab:

![The Import into group dialog in the web administrator](docs/images/web-import-into-group.png)

The web part is the `webadmin/` folder inside the extension zip. Web Support serves it from the engine, so there is nothing to install in the web administrator itself. After you install or update the extension, restart OIE and reload the browser.

## Role-Based Access Control

With the [Role-Based Access Control](https://github.com/diridium-com/role-based-access-control) plugin installed, the role editor shows a **Configuration Map Groups** section. The picture shows the first two of its five permissions:

![The Configuration Map Groups section in the role editor](docs/images/rbac-role-editor.png)

- **View Config Map Groups**: shows the Config Map Groups tab with its entries, its Refresh task, Export Group and Export All Groups.
- **Save Config Map Groups**: New, Rename, Delete and reorder groups, move entries between groups, Rename Key, Import into Group, and Save.
- **View Config Map Usage** (new in 1.4.0): Where Used, and Missing / Unused. Without it, Rename Key still works, but doesn't list the places that use the old key. It is separate because the dialogs show lines from channels, code templates, global scripts, alerts and mail settings. Roles made before 1.4.0 don't have it, so tick it for the roles that may see those lines. Channels that a role may not see are left out, and the dialogs say so.
- **View Config Map History** (new in 1.7.0): History, with old and new values.
- **Manage Config Map History** (new in 1.7.0): choosing how long the history is kept, and deleting it. Roles made before 1.7.0 have neither of these two, so tick them where needed. Restoring an old value needs the same permissions as editing an entry.

The tab reads the configuration map through the plugin's own API call, so View Config Map Groups is enough to see the entries. It doesn't need the engine's **View Configuration Map**. Adding, editing, renaming, removing or importing entries does need the engine's **Edit Configuration Map**. A role with Save Config Map Groups but without Edit Configuration Map can still organise groups: a save that only changes groups doesn't send the map. Without Save Config Map Groups, the tab is read-only in both the Swing and the web administrator. The server enforces the same permissions. The permissions are registered when the engine starts, so restart it after installing or updating this plugin.

### Hide the built-in Configuration Map tab

The built-in **Configuration Map** tab stays in Settings next to Config Map Groups. If you don't want a user to see it anymore, untick **viewConfigurationMap** in the **Configuration Map** section of that user's role:

![The Configuration Map section in the role editor, with viewConfigurationMap and editConfigurationMap unticked](docs/images/rbac-hide-configuration-map.png)

After the user logs in again, Settings shows Config Map Groups but no Configuration Map tab:

![Settings with the Config Map Groups tab and without the Configuration Map tab](docs/images/settings-without-configuration-map.png)

- Leave **editConfigurationMap** ticked if the user should still add, edit, remove or import entries in Config Map Groups. The built-in tab stays hidden, because it only appears with viewConfigurationMap. Untick both, as in the picture, if the user should only organise groups.
- The role needs **View Config Map Groups** to see the entries, and **Save Config Map Groups** to change groups.
- This works in the Swing and the web administrator. It needs Configuration Map Groups 1.2.0 or later: older versions read the map through the engine's own call, so the Config Map Groups tab failed with `Missing permission: viewConfigurationMap`.
- A user with View Config Map Groups can read every configuration map value through this plugin, the same as with viewConfigurationMap. Only give it to roles that may see those values.

## How it stores data

- The tab reads the configuration map through the plugin's own call, `GET /api/extensions/configmapgroups/configurationMap`. It returns the same data as `GET /api/server/configurationMap`, but needs View Config Map Groups instead of the engine's View Configuration Map.
- The configuration map is saved through the normal API (`PUT /api/server/configurationMap`), the same way the built-in tab saves it, but only when you changed entries. A save that only changes groups leaves the map alone.
- The group layout is saved as this plugin's properties (`PUT /api/extensions/Configuration Map Groups/properties`), as two JSON values: the list of groups and a key-to-group map. Assignments for keys that no longer exist are dropped when you save.
- The change history is stored in OIE's database, in the CONFIGURATION table under the category `Configuration Map Groups History`, see [Old passwords in the history](#old-passwords-in-the-history).
- Before it saves, the tab checks whether the map (when you changed entries) or the groups changed on the server since you loaded them, for example in the built-in tab or by another user. If they did, the tab asks before it overwrites those changes.

### Configuration map in the database

OIE can store the configuration map in its database instead of `appdata/configuration.properties`. Set this in `mirth.properties` and restart OIE:

```
configurationmap.location = database
```

The plugin works the same in both modes, because it only uses the API. When you switch, OIE does not copy the map over: export it with the built-in **Export Map** before the switch and import it with the built-in **Import Map** after. Your groups are kept, so the entries land in their groups again. Don't use Import into Group for this, because it would put every entry into one group.

## Install

### From the Community Store

With the [OIE Community Store](https://github.com/gibson9583/oie-community-store) installed, find **Configuration Map Groups** in the store, install it, and restart the OIE server. The store verifies the zip's SHA-256 before it installs it, and shows new versions under Updates.

### By hand

1. Download `configmapgroups-1.7.0.zip` from the [releases](https://github.com/matthydehoog/config_map_groups/releases). The release notes list its SHA-256.
2. In the Administrator, go to **Extensions** > **Install Extension** and choose `configmapgroups-1.7.0.zip`.
3. Restart the OIE server, then log in to the Administrator again.

The plugin is marked compatible with OIE 4.6.0, 4.6.1, 4.7.0 and 4.7.1 (the `mirthVersion` entry in `plugin.xml`). OIE only loads a plugin whose list contains its exact version, so add other versions there if you need them.

The server and client jars in a release are signed with the X Connections code-signing key, a self-signed certificate with a DigiCert timestamp, the same as the other X Connections plugins. The OIE and BridgeLink launchers don't check signatures. The Mirth Connect Administrator Launcher (MCAL) refuses self-signed jars unless it runs with `-Dallow-self-signed` in its `launcher.vmoptions`. Check a jar by hand with `jarsigner -verify -certs configmapgroups-client.jar`.

## Build from source

You need JDK 17 or newer and an installed OIE (the folder that contains `server-lib` and `client-lib`):

```
./build.sh /opt/oie
```

The zip is written to `build/configmapgroups-1.7.0.zip`.

To sign the jars with your own certificate, pass a PKCS12 keystore. The password is read from the environment, so it stays off the command line:

```
SIGN_KEYSTORE=/path/to/codesign.p12 SIGN_STOREPASS=... ./build.sh /opt/oie
```

The alias is `x-connections` (`SIGN_ALIAS` to change it). The build checks the signatures and stops if a jar isn't signed.

## Releasing

1. Set the new version in `plugin.xml` (`pluginVersion`), `webadmin/plugin.json` (`version`), `oie.json` (`version`), `build.sh` (`VERSION`) and the zip name in this README. The build checks that they agree (`.github/scripts/check-versions.sh`).
2. Merge the pull request.
3. Push a tag `v<version>` on the merge commit, for example `git tag v1.7.0 && git push origin v1.7.0`.

The `Build` workflow builds and tests every pull request and push to `main` against OIE 4.6.0, unsigned. On a version tag it also builds the zip, signs the server and client jars in the `sign` job, and creates the GitHub release with the zip and its SHA-256. The `sign` job runs in the GitHub environment `release`, which holds the secrets `SIGNING_KEYSTORE_BASE64` (the PKCS12 file in base64) and `SIGNING_STOREPASS`, limited to `v*` tags. Without those secrets the job fails, so every release is signed. The keystore itself is never committed.

After the release is created, the `catalog` job (`.github/workflows/catalog-pr.yml`) files the Community Store entry: it reads `oie.json` at the tag, computes the zip's SHA-256, pushes a branch `configmapgroups-<version>` to the fork `matthydehoog/oie-community-catalog` and opens a pull request on [gibson9583/oie-community-catalog](https://github.com/gibson9583/oie-community-catalog). It needs the repository secret `CATALOG_TOKEN`, a classic personal access token with the `public_repo` scope; without it the job is skipped with a notice. A release that is published by hand starts the same workflow, and it can also be run by hand for an existing tag.

The web tab is plain JavaScript and needs no npm packages. Its source is in `web-src/`. The web administrator loads a plugin as one file, so `tools/build-web.mjs` combines the source into `webadmin/web/plugin.js`, and that built file is committed. After you edit `web-src/`, rebuild it with Node 18 or newer:

```
node tools/build-web.mjs
```

To run the checks:

```
./test.sh /opt/oie                  # group layout, usage search and change history (Java)
node test/web/layout.test.mjs       # web tab helpers and a render check
```

## Known limits

- The built-in Configuration Map tab can't be replaced or hidden by a plugin, so both tabs exist side by side. With the Role-Based Access Control plugin you can hide it per role, see [Hide the built-in Configuration Map tab](#hide-the-built-in-configuration-map-tab). The built-in Import Map and Export Map buttons still work on the whole map and don't know about groups.
- Saving entry changes replaces the whole map, the same as in the built-in tab. The check for changes made elsewhere lowers the risk, but it doesn't lock the map.
- Groups are one level deep. There are no nested groups.

## License

Mozilla Public License 2.0, see `LICENSE`.
