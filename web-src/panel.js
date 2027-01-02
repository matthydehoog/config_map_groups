// SPDX-License-Identifier: MPL-2.0
// Config Map Groups tab for the OIE web administrator (Web Support plugin).
// Plain JavaScript (no build step): React comes from platform.React and the
// elements are made with React.createElement.
//
// It shows the same data as the Swing tab: the configuration map, plus the
// group layout stored as the "Configuration Map Groups" plugin properties.
import {
    PLUGIN_NAME, UNGROUPED, propsToObject, layoutFromProps, layoutToProps,
    mapToRows, rowsToMap, validateRows, fingerprint, isValidGroupName,
    rowsToPropertiesFile, exportHeader, parsePropertiesFile, groupFromHeader, GROUP_FILE_EXTENSION,
    readLayoutLenient, layoutFingerprint, changedElsewhereWarning, exportFileName, allGroupFiles, zipFiles,
    importPlan, usageReport, USAGE_OTHER_MAPS, USAGE_UNRESOLVED, USAGE_POSSIBLE, USAGE_SEARCHED,
    checkReport, CHECK_MISSING, CHECK_MAYBE_MISSING, CHECK_PART, CHECK_UNUSED,
    RENAME_KEPT, renameProblem, renameHint, renameConsequences,
    HISTORY_RESTORE, HISTORY_CLEAR_WARNING, HISTORY_DAYS, historyDaysLabel, historyShorterWarning, historyReport, filterHistory, restorePlan
} from './layout.js';

const TAB_LABEL = 'Config Map Groups';
const TASK_GROUP = 'settings_' + TAB_LABEL;
const ALL = '\u0000all';
const NONE = '\u0000ungrouped';
const DRAG_MIME = 'application/x-configmapgroups-rows';

let nextId = 1;
const withIds = rows => rows.map(r => ({ ...r, _id: nextId++ }));

export function register(platform) {
    const React = platform.React;
    const h = React.createElement;
    const { useState, useEffect, useRef } = React;
    const api = platform.api;
    const { taskButton, toast, confirmDialog, promptDialog, saveFile, downloadFile, pickFile } = platform.ui;

    // With a role-based authorization plugin (Role-Based Access Control), changing groups
    // needs "Save Config Map Groups"; changing the entries themselves also needs the engine's
    // Edit Configuration Map. A save that only changes groups doesn't send the map. Without
    // such a plugin, or on a web client without checkTask, everything is allowed; the server
    // checks again on save.
    // Reads the map through the plugin's own REST call, which needs View Config Map Groups
    // rather than the engine's View Configuration Map, so a role can use this tab while the
    // built-in Configuration Map tab is hidden. Same response shape as GET /server/configurationMap.
    const readConfigurationMap = () => api.get('/extensions/configmapgroups/configurationMap');

    const allowed = (group, task) => (typeof platform.checkTask === 'function' ? platform.checkTask(group, task) !== false : true);
    const mayEdit = () => allowed(TASK_GROUP, 'doSave');
    const mayShowUsages = () => allowed(TASK_GROUP, 'doShowUsages');
    const mayCheckEntries = () => allowed(TASK_GROUP, 'doCheckEntries');
    const mayShowHistory = () => allowed(TASK_GROUP, 'doShowHistory');
    const mayManageHistory = () => allowed(TASK_GROUP, 'doManageHistory');
    const mayEditEntries = () => mayEdit() && allowed('settings_Configuration Map', 'doSave');

    // The Import into Group dialog: pick a group, and see what the import would do to each
    // entry. planFor(option) gives the plan for a chosen group. Resolves with the chosen
    // option, or null when cancelled.
    function importDialog(message, options, initial, showValues, planFor) {
        const ui = platform.ui;
        const el = ui.h;
        return new Promise(resolve => {
            let done = false;
            const finish = v => { if (!done) { done = true; resolve(v); } };
            const sel = ui.select(options, initial, { style: { flex: '1', minWidth: '0' }, 'aria-label': 'Import into' });
            const show = el('input', { type: 'checkbox', checked: showValues });
            const summary = el('div', { style: { margin: '10px 0 6px', fontWeight: '600' }, role: 'status' });
            const tbody = el('tbody');
            const shown = v => (v === '' ? '(blank)' : show.checked ? v : '********');
            const cell = (text, muted) => el('td', {
                title: text,
                style: { maxWidth: '190px', overflow: 'hidden', textOverflow: 'ellipsis', opacity: muted ? '0.55' : '1' }
            }, text);
            const update = () => {
                const plan = planFor(sel.value);
                summary.textContent = `${plan.empty ? 'Nothing would change' : 'This import'}: ${plan.summary}.`;
                tbody.replaceChildren(...plan.changes.map(c => {
                    const muted = c.kind === 'unchanged';
                    return el('tr', null,
                        cell(c.key, muted),
                        cell(c.description, muted),
                        cell(c.current ? shown(c.current.value) : '', muted),
                        cell(shown(c.incoming.value), muted),
                        cell(c.current ? c.current.comment : '', muted),
                        cell(c.incoming.comment, muted));
                }));
            };
            sel.addEventListener('change', update);
            show.addEventListener('change', update);
            update();
            const headers = ['Key', 'Change', 'Current value', 'New value', 'Current comment', 'New comment'];
            ui.modal({
                title: 'Import into group',
                size: 'wide',
                body: el('div', null,
                    el('div', { style: { overflowWrap: 'anywhere' } }, message),
                    el('div', { style: { display: 'flex', gap: '10px', alignItems: 'center', marginTop: '10px' } },
                        el('span', null, 'Import into:'), sel,
                        el('label', { style: { display: 'flex', gap: '4px', alignItems: 'center' } }, show, 'Show values')),
                    summary,
                    el('div', { style: { overflow: 'auto', maxHeight: '45vh' } },
                        el('table', { class: 'dt' }, el('thead', null, el('tr', null, headers.map(t => el('th', null, t)))), tbody)),
                    el('div', { style: { marginTop: '10px' } }, "Entries that aren't in the file are not changed. Click Save afterwards to store the import.")),
                onClose: () => finish(null),
                buttons: [
                    { label: 'Cancel', onClick: () => finish(null) },
                    { label: 'Import', primary: true, onClick: () => finish(sel.value) }
                ]
            });
        });
    }

    // Parts of the Where used and the Missing and unused dialog. columns is a list of [title, field].
    const reportTable = (rows, columns) => {
        const el = platform.ui.h;
        const cell = (text, mono) => el('td', {
            title: text,
            style: { whiteSpace: 'normal', overflowWrap: 'break-word', minWidth: '70px', maxWidth: '300px', verticalAlign: 'top', ...(mono ? { fontFamily: 'monospace' } : {}) }
        }, text);
        return el('div', { style: { overflow: 'auto', maxHeight: '40vh' } },
            el('table', { class: 'dt' },
                el('thead', null, el('tr', null, columns.map(([title]) => el('th', null, title)))),
                el('tbody', null, rows.map(r => el('tr', null, columns.map(([, field]) => cell(r[field], field === 'text')))))));
    };
    const reportLine = (text, style = {}) => platform.ui.h('div', { style: { margin: '6px 0', overflowWrap: 'anywhere', ...style } }, text);
    const PLACE_COLUMNS = [['Type', 'type'], ['Name', 'name'], ['Location', 'location'], ['Line', 'text']];
    const KEY_COLUMNS = [['Key', 'key'], ...PLACE_COLUMNS];

    // The Missing and unused dialog: a check of the whole configuration map.
    function checkDialog(report) {
        const ui = platform.ui;
        const section = (title, rows, columns, ...notes) => (rows.length
            ? [reportLine(title, { marginTop: '16px', fontWeight: '600' }), ...notes.filter(Boolean).map(n => reportLine(n)), reportTable(rows, columns)]
            : []);
        ui.modal({
            title: 'Missing and unused',
            size: 'wide',
            body: ui.h('div', null, [
                reportLine(report.summary, { fontWeight: '600' }),
                ...report.warnings.map(w => reportLine(w)),
                ...section(`Missing (${report.missingKeys})`, report.missing, KEY_COLUMNS, CHECK_MISSING, report.part && CHECK_PART),
                ...section(`Possibly missing (${report.maybeMissingKeys})`, report.maybeMissing, KEY_COLUMNS, CHECK_MAYBE_MISSING),
                ...section(`Possibly unused (${report.unused.length})`, report.unused, [['Key', 'key'], ['Group', 'group'], ['Found', 'found']], CHECK_UNUSED),
                ...section(`Check yourself (${report.unresolved.length})`, report.unresolved, PLACE_COLUMNS, USAGE_UNRESOLVED),
                reportLine(USAGE_SEARCHED, { marginTop: '12px' })
            ]),
            buttons: [{ label: 'Close', primary: true }]
        });
    }

    // What the Where used and the Rename key dialog show: every place that uses the chosen entries.
    function usageBody(keys, report) {
        const showKey = keys.length > 1;
        const table = (rows, withKey) => reportTable(rows, withKey ? KEY_COLUMNS : PLACE_COLUMNS);
        const line = reportLine;
        return [
            line(report.summary, { fontWeight: '600' }),
            ...report.warnings.map(w => line(w)),
            ...(report.rows.length ? [table(report.rows, showKey)] : []),
            ...(report.possible ? [line(USAGE_POSSIBLE)] : []),
            ...(report.otherMaps ? [line(USAGE_OTHER_MAPS)] : []),
            ...(report.unresolved.length ? [line(USAGE_UNRESOLVED, { marginTop: '16px' }), table(report.unresolved, false)] : []),
            line(USAGE_SEARCHED, { marginTop: '12px' })
        ];
    }

    function usageDialog(keys, report) {
        platform.ui.modal({
            title: 'Where used',
            size: 'wide',
            body: platform.ui.h('div', null, usageBody(keys, report)),
            buttons: [{ label: 'Close', primary: true }]
        });
    }

    // The Rename key dialog: asks for the new key, and shows the places that use the old one.
    // report is null when those are not known; notSearched then says why. Resolves with the new
    // key, or null when cancelled.
    function renameDialog(currentKey, usedKey, otherKeys, report, notSearched) {
        const ui = platform.ui;
        const el = ui.h;
        return new Promise(resolve => {
            const input = el('input', { type: 'text', value: currentKey, 'aria-label': 'New key', style: { flex: '1', minWidth: '160px' } });
            const message = el('div', { role: 'status', style: { minHeight: '1.5em', margin: '4px 0', overflowWrap: 'anywhere' } });
            const newKey = () => input.value.trim();
            const problem = () => renameProblem(newKey(), otherKeys);
            const update = () => { message.textContent = problem() || renameHint(newKey()) || ''; };
            // False keeps the dialog open.
            const rename = () => {
                if (problem()) { update(); input.focus(); return false; }
                resolve(newKey() === currentKey ? null : newKey());
                return true;
            };
            input.addEventListener('input', update);
            update();
            const dialog = ui.modal({
                title: 'Rename key',
                size: 'wide',
                body: el('div', null, [
                    el('div', { style: { display: 'flex', flexWrap: 'wrap', gap: '10px', alignItems: 'center' } },
                        el('span', { style: { overflowWrap: 'anywhere' } }, `Rename "${currentKey}" to:`), input),
                    message,
                    reportLine(RENAME_KEPT),
                    ...renameConsequences(usedKey, currentKey, !!report && report.rows.length > 0).map(l => reportLine(l)),
                    ...(report ? usageBody([usedKey], report) : [reportLine(notSearched)])
                ]),
                onClose: () => resolve(null),
                buttons: [
                    { label: 'Cancel', onClick: () => { resolve(null); } },
                    { label: 'Rename', primary: true, onClick: rename }
                ]
            });
            input.addEventListener('keydown', e => {
                if (e.key !== 'Enter' || e.isComposing || e.keyCode === 229) return;
                e.preventDefault();
                if (rename()) dialog.close();
            });
            input.select();
        });
    }

    const loadHistory = async () => historyReport(
        await api.get('/extensions/configmapgroups/history', undefined, { accept: 'text/plain' }),
        time => new Date(time).toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'medium' }));

    // The History dialog: who changed which entry and when. Resolves with the change whose old
    // value the user wants back, or null when closed.
    function historyDialog(first, initialFilter, valuesShown) {
        const ui = platform.ui;
        const el = ui.h;
        return new Promise(resolve => {
            let report = first;
            let dialog = null;
            const filter = el('input', { type: 'search', value: initialFilter, placeholder: 'Filter by key or user', 'aria-label': 'Filter by key or user', style: { flex: '1', minWidth: '160px' } });
            const show = el('input', { type: 'checkbox', checked: valuesShown });
            const summary = el('div', { role: 'status', style: { margin: '10px 0 6px', fontWeight: '600' } });
            const tbody = el('tbody');
            const notes = el('div');
            const days = el('select', { 'aria-label': 'Keep changes for' });
            const clear = el('button', { type: 'button', class: 'btn btn-danger' }, 'Delete history');
            const value = state => (!state ? '' : state.value === '' ? '(blank)' : show.checked ? state.value : '********');
            const cell = text => el('td', { title: text, style: { maxWidth: '170px', overflow: 'hidden', textOverflow: 'ellipsis' } }, text);
            const update = () => {
                const shown = filterHistory(report.changes, filter.value);
                summary.textContent = report.summary(shown.length);
                tbody.replaceChildren(...shown.map(c => {
                    const restore = el('button', { type: 'button', class: 'btn', title: 'Put the old value and comment back' }, 'Restore');
                    restore.addEventListener('click', () => { resolve(c); dialog.close(); });
                    // First, so that it is visible without scrolling sideways.
                    return el('tr', null,
                        el('td', null, c.before && mayEditEntries() ? restore : ''),
                        cell(c.time), cell(c.who), cell(c.key), cell(c.what), cell(value(c.before)), cell(value(c.after)),
                        cell(c.before ? c.before.comment : ''), cell(c.after ? c.after.comment : ''));
                }));
            };
            const setBusy = busy => {
                days.disabled = busy || !mayManageHistory();
                clear.disabled = busy || !mayManageHistory() || report.days === 0;
            };
            const showReport = next => {
                report = next;
                const choices = HISTORY_DAYS.includes(report.days) ? HISTORY_DAYS : [report.days, ...HISTORY_DAYS];
                days.replaceChildren(...choices.map(d => el('option', { value: String(d) }, historyDaysLabel(d))));
                days.value = String(report.days);
                notes.replaceChildren(...report.notes.map(n => reportLine(n)));
                setBusy(false);
                update();
            };
            // Makes a change on the server, and shows the history as it is after that.
            const change = async call => {
                setBusy(true);
                try {
                    await call();
                    showReport(await loadHistory());
                } catch (e) {
                    toast(`The change history could not be changed: ${e.message || e}`, 'error');
                    showReport(report);
                }
            };
            filter.addEventListener('input', update);
            show.addEventListener('change', update);
            days.addEventListener('change', async () => {
                const chosen = Number(days.value);
                const warning = historyShorterWarning(report.days, chosen);
                if (warning && !(await confirmDialog('Keep changes for', warning, { okLabel: 'Delete', danger: true }))) { days.value = String(report.days); return; }
                change(() => api.post('/extensions/configmapgroups/history/days', undefined, { params: { days: chosen } }));
            });
            clear.addEventListener('click', async () => {
                if (await confirmDialog('Delete history', HISTORY_CLEAR_WARNING, { okLabel: 'Delete', danger: true })) change(() => api.post('/extensions/configmapgroups/history/_clear'));
            });
            showReport(first);
            const headers = ['', 'Time', 'User', 'Key', 'Change', 'Old value', 'New value', 'Old comment', 'New comment'];
            dialog = ui.modal({
                title: 'History',
                size: 'wide',
                body: el('div', null, [
                    el('div', { style: { display: 'flex', flexWrap: 'wrap', gap: '10px', alignItems: 'center' } }, filter,
                        el('label', { style: { display: 'flex', gap: '4px', alignItems: 'center' } }, show, 'Show values')),
                    summary,
                    el('div', { style: { overflow: 'auto', maxHeight: '45vh' } },
                        el('table', { class: 'dt' }, el('thead', null, el('tr', null, headers.map(t => el('th', null, t)))), tbody)),
                    notes,
                    ...(mayEditEntries() ? [reportLine(HISTORY_RESTORE)] : []),
                    el('div', { style: { display: 'flex', flexWrap: 'wrap', gap: '10px', alignItems: 'center', marginTop: '12px' } },
                        el('label', { style: { display: 'flex', gap: '6px', alignItems: 'center', whiteSpace: 'nowrap' } }, 'Keep changes for:', days), clear)
                ]),
                onClose: () => resolve(null),
                buttons: [{ label: 'Close', primary: true }]
            });
        });
    }

    function ConfigMapGroupsPanel({ setTasks, setSave, markDirty, markClean }) {
        const [rows, setRows] = useState([]);
        const [groups, setGroups] = useState([]);
        const [selectedGroup, setSelectedGroup] = useState(ALL);
        const [checked, setChecked] = useState(() => new Set());
        const [filter, setFilter] = useState('');
        const [showValues, setShowValues] = useState(false);
        const [phase, setPhase] = useState('loading');
        const [error, setError] = useState('');
        const [busy, setBusy] = useState(false);
        const canEdit = mayEdit();
        const canEditEntries = mayEditEntries();
        const canShowUsages = mayShowUsages();
        const canCheckEntries = mayCheckEntries();
        const canShowHistory = mayShowHistory();
        const [dropTarget, setDropTarget] = useState(null);
        const loadedRef = useRef('');
        const loadedLayoutRef = useRef('');
        const selectedRef = useRef(selectedGroup);
        selectedRef.current = selectedGroup;
        const showValuesRef = useRef(showValues);
        showValuesRef.current = showValues;
        const stateRef = useRef({ rows, groups });
        stateRef.current = { rows, groups };
        const checkedRef = useRef(checked);
        checkedRef.current = checked;
        const mounted = useRef(true);
        useEffect(() => () => { mounted.current = false; }, []);

        const dirtyRef = useRef(false);
        const dirty = () => { dirtyRef.current = true; markDirty(); };
        const clean = () => { dirtyRef.current = false; markClean(); };

        async function refresh() {
            if (dirtyRef.current && !(await confirmDialog('Refresh', 'Any unsaved changes will be lost. Continue?', { okLabel: 'Discard changes' }))) return;
            load();
        }

        async function load() {
            setBusy(true);
            setPhase(p => (p === 'ready' ? 'ready' : 'loading'));
            try {
                const [rawMap, rawProps] = await Promise.all([
                    readConfigurationMap(),
                    api.extensions.properties(PLUGIN_NAME).catch(() => null)
                ]);
                if (!mounted.current) return;
                let layout;
                try {
                    layout = layoutFromProps(propsToObject(rawProps));
                } catch (e) {
                    toast(`${e.message} All entries are shown as ungrouped.`, 'warn');
                    layout = { groups: [], assignments: {} };
                }
                // savedKey: the key the entry has on the server, which channels use until a rename is saved.
                const nextRows = withIds(mapToRows(rawMap, layout.assignments)).map(r => ({ ...r, savedKey: r.key }));
                loadedRef.current = fingerprint(nextRows);
                loadedLayoutRef.current = layoutFingerprint(layout);
                setRows(nextRows);
                setGroups(layout.groups);
                setChecked(new Set());
                setSelectedGroup(g => (g === ALL || g === NONE || layout.groups.includes(g) ? g : ALL));
                setPhase('ready');
                clean();
            } catch (e) {
                if (!mounted.current) return;
                setError(String(e.message || e));
                setPhase('error');
            } finally {
                if (mounted.current) setBusy(false);
            }
        }

        async function save() {
            const { rows: current, groups: currentGroups } = stateRef.current;
            const problem = validateRows(current);
            if (problem) { toast(problem, 'warn'); return false; }
            // Only send the map when entries changed: a save that only changes groups then
            // needs no Edit Configuration Map permission and can't overwrite entries changed
            // elsewhere.
            const mapChanged = fingerprint(current) !== loadedRef.current;
            if (mapChanged && !mayEditEntries()) {
                toast("You can change groups, but your role can't change the configuration map entries. Refresh to undo the entry changes, then save again.", 'warn');
                return false;
            }
            setBusy(true);
            let mapSaved = false;
            try {
                const [rawMap, rawProps] = await Promise.all([
                    readConfigurationMap(),
                    api.extensions.properties(PLUGIN_NAME).catch(() => null)
                ]);
                const serverRows = mapToRows(rawMap, {});
                const mapElsewhere = mapChanged && fingerprint(serverRows) !== loadedRef.current;
                const layoutElsewhere = layoutFingerprint(readLayoutLenient(rawProps)) !== loadedLayoutRef.current;
                const warning = changedElsewhereWarning(mapElsewhere, layoutElsewhere);
                if (warning) {
                    const ok = await confirmDialog('Changed on the server', warning, { okLabel: 'Save anyway', danger: true });
                    if (!ok) return false;
                }
                // When the map isn't sent, keep the assignments of the keys the server has now.
                const groupByKey = new Map(current.map(r => [r.key, r.group]));
                const props = layoutToProps(currentGroups, mapChanged ? current : serverRows.map(r => ({ ...r, group: groupByKey.get(r.key) ?? null })));
                if (mapChanged) {
                    await api.server.setConfigurationMap(rowsToMap(current));
                    mapSaved = true;
                    loadedRef.current = fingerprint(current);
                    const sentKeys = new Map(current.map(r => [r._id, r.key]));
                    setRows(rs => rs.map(r => (sentKeys.has(r._id) ? { ...r, savedKey: sentKeys.get(r._id) } : r)));
                }
                await api.extensions.setProperties(PLUGIN_NAME, props);
                loadedLayoutRef.current = layoutFingerprint(readLayoutLenient(props));
                clean();
                toast(mapChanged ? 'Configuration map and groups saved' : 'Groups saved');
                return true;
            } catch (e) {
                toast(mapSaved ? `The configuration map was saved, but its groups were not. Click Save again to store the groups. ${e.message || e}` : `Save failed: ${e.message || e}`, 'error');
                return false;
            } finally {
                if (mounted.current) setBusy(false);
            }
        }

        useEffect(() => { load(); }, []);

        // Re-declared when busy/phase change; save() and the group handlers read
        // the latest rows and groups through stateRef.
        useEffect(() => {
            setSave(save);
            setTasks(`${TAB_LABEL} Tasks`, [
                taskButton('Refresh', 'refresh', () => refresh(), { group: TASK_GROUP, task: 'doRefresh', disabled: busy }),
                taskButton('Save', 'save', () => save(), { group: TASK_GROUP, task: 'doSave', primary: true, disabled: busy || phase !== 'ready' }),
                taskButton('New Group', 'plus', () => newGroup(), { group: TASK_GROUP, task: 'doNewGroup', disabled: phase !== 'ready' || !canEdit }),
                taskButton('Rename Key', 'edit', () => renameKey(), { group: TASK_GROUP, task: 'doRenameKey', disabled: busy || phase !== 'ready' || !canEditEntries }),
                taskButton('Where Used', 'search', () => showUsages(), { group: TASK_GROUP, task: 'doShowUsages', disabled: busy || phase !== 'ready' }),
                taskButton('Missing / Unused', 'search', () => checkEntries(), { group: TASK_GROUP, task: 'doCheckEntries', disabled: busy || phase !== 'ready' }),
                taskButton('History', 'clock', () => showHistory(), { group: TASK_GROUP, task: 'doShowHistory', disabled: busy || phase !== 'ready' }),
                taskButton('Import Into Group', 'import', () => importIntoGroup(selectedRef.current), { group: TASK_GROUP, task: 'doImportIntoGroup', disabled: phase !== 'ready' || !canEditEntries }),
                taskButton('Export Group', 'export', () => exportGroup(selectedRef.current), { group: TASK_GROUP, task: 'doExportGroup', disabled: phase !== 'ready' }),
                taskButton('Export All Groups', 'export', () => exportAllGroups(), { group: TASK_GROUP, task: 'doExportAllGroups', disabled: phase !== 'ready' })
            ]);
        }, [busy, phase, canEdit, canEditEntries]);

        // ---------------------------------------------------------------- groups

        async function askName(title, initial) {
            let name = await promptDialog(title, 'Group name', initial);
            while (name !== null) {
                name = name.trim();
                const taken = stateRef.current.groups.some(g => g.toLowerCase() === name.toLowerCase() && g !== initial);
                if (!isValidGroupName(name)) toast(`Enter a name of 1 to 100 characters, other than ${UNGROUPED}.`, 'warn');
                else if (taken) toast(`A group named "${name}" already exists.`, 'warn');
                else return name;
                name = await promptDialog(title, 'Group name', name);
            }
            return null;
        }

        async function newGroup() {
            if (!mayEdit()) return;
            const name = await askName('New group', '');
            if (!name) return;
            setGroups(g => [...g, name]);
            setSelectedGroup(name);
            dirty();
        }

        async function renameGroup(old) {
            if (!mayEdit()) return;
            const name = await askName(`Rename group "${old}"`, old);
            if (!name || name === old) return;
            setGroups(g => g.map(x => (x === old ? name : x)));
            setRows(rs => rs.map(r => (r.group === old ? { ...r, group: name } : r)));
            setSelectedGroup(name);
            dirty();
        }

        async function deleteGroup(name) {
            if (!mayEdit()) return;
            const count = stateRef.current.rows.filter(r => r.group === name).length;
            const ok = await confirmDialog('Delete group',
                `Delete group "${name}"?${count ? ` Its ${count} ${count === 1 ? 'entry is' : 'entries are'} kept and become ungrouped.` : ''}`,
                { okLabel: 'Delete', danger: true });
            if (!ok) return;
            setGroups(g => g.filter(x => x !== name));
            setRows(rs => rs.map(r => (r.group === name ? { ...r, group: null } : r)));
            setSelectedGroup(NONE);
            dirty();
        }

        // Gives the ticked entry another key. The dialog also shows the places that use the old key;
        // those are not changed. Like every other change, the rename is stored on Save.
        async function renameKey() {
            if (!mayEditEntries()) return;
            const ticked = stateRef.current.rows.filter(r => checkedRef.current.has(r._id));
            if (ticked.length !== 1 || ticked[0].key.trim() === '') { toast('Tick one entry to rename.', 'warn'); return; }
            const row = ticked[0];
            const usedKey = row.savedKey || row.key;
            let report = null;
            let notSearched = "Your role can't see where entries are used. Places that use the old key are not changed.";
            if (mayShowUsages()) {
                setBusy(true);
                try {
                    report = usageReport([usedKey], await api.post('/extensions/configmapgroups/usages', { string: [usedKey] }, { wrapKey: 'set', accept: 'text/plain' }));
                } catch (e) {
                    notSearched = `Could not search where "${usedKey}" is used: ${e.message || e}. Places that use it are not changed.`;
                } finally {
                    if (mounted.current) setBusy(false);
                }
                if (!mounted.current) return;
            }
            const otherKeys = stateRef.current.rows.filter(r => r._id !== row._id).map(r => r.key);
            const key = await renameDialog(row.key, usedKey, otherKeys, report, notSearched);
            if (key === null || !mounted.current) return;
            setRows(rs => rs.map(r => (r._id === row._id ? { ...r, key } : r)));
            // The filter can be on the old key.
            setFilter(f => (key.toLowerCase().includes(f.trim().toLowerCase()) ? f : ''));
            dirty();
            toast(`Renamed "${row.key}" to "${key}". Click Save to store the change.`);
        }

        // Shows where the ticked entries are used. The server searches what is saved there.
        async function showUsages() {
            const keys = [...new Set(stateRef.current.rows.filter(r => checkedRef.current.has(r._id) && r.key.trim() !== '').map(r => r.key))];
            if (!keys.length) { toast('Tick one or more entries to see where they are used.', 'warn'); return; }
            setBusy(true);
            try {
                const raw = await api.post('/extensions/configmapgroups/usages', { string: keys }, { wrapKey: 'set', accept: 'text/plain' });
                if (mounted.current) usageDialog(keys, usageReport(keys, raw));
            } catch (e) {
                toast(`Could not search where the entries are used: ${e.message || e}`, 'error');
            } finally {
                if (mounted.current) setBusy(false);
            }
        }

        // Checks all entries the tab shows, also those not saved yet, against what is saved on the
        // server: which keys are used but don't exist, and which entries nothing seems to use.
        async function checkEntries() {
            const groupByKey = new Map(stateRef.current.rows.filter(r => r.key.trim() !== '').map(r => [r.key, r.group || UNGROUPED]));
            setBusy(true);
            try {
                const raw = await api.post('/extensions/configmapgroups/check', { string: [...groupByKey.keys()] }, { wrapKey: 'set', accept: 'text/plain' });
                if (mounted.current) checkDialog(checkReport(groupByKey, raw));
            } catch (e) {
                toast(`Could not check for missing and unused entries: ${e.message || e}`, 'error');
            } finally {
                if (mounted.current) setBusy(false);
            }
        }

        // Shows who changed which entry and when. With one entry ticked, the dialog starts with the
        // changes of that entry. A restored value is stored on Save, like every other change.
        async function showHistory() {
            const ticked = stateRef.current.rows.filter(r => checkedRef.current.has(r._id));
            let report;
            setBusy(true);
            try {
                report = await loadHistory();
            } catch (e) {
                toast(`Could not load the change history: ${e.message || e}`, 'error');
                return;
            } finally {
                if (mounted.current) setBusy(false);
            }
            if (!mounted.current) return;
            const change = await historyDialog(report, ticked.length === 1 ? ticked[0].savedKey || ticked[0].key : '', showValuesRef.current);
            if (!change || !mounted.current || !mayEditEntries()) return;
            const { rows: current, groups: currentGroups } = stateRef.current;
            const plan = restorePlan(current, currentGroups, change);
            if (plan.problem) { toast(plan.problem, 'warn'); return; }
            const row = plan.added ? { ...plan.row, _id: nextId++ } : plan.row;
            setRows(rs => (plan.added ? [...rs, row] : rs.map(r => (r._id === row._id ? { ...r, value: row.value, comment: row.comment } : r))));
            setSelectedGroup(g => (g === ALL || (g === NONE ? !row.group : g === row.group) ? g : ALL));
            setFilter(f => (row.key.toLowerCase().includes(f.trim().toLowerCase()) ? f : ''));
            setChecked(new Set([row._id]));
            dirty();
            toast(`Restored "${row.key}" as it was before ${change.time}. Click Save to store the change.`);
        }

        // Exports what the tab shows (unsaved edits included) for one group, the
        // ungrouped entries or all entries, as a group file (.cmgroup).
        async function exportGroup(id) {
            const { rows: current } = stateRef.current;
            const all = id === ALL;
            const group = all || id === NONE ? null : id;
            const selected = current.filter(r => r.key.trim() !== '' && (all || (group === null ? !r.group : r.group === group)));
            const label = all ? 'All entries' : group === null ? UNGROUPED : group;
            if (!selected.length) { toast(`"${label}" has no entries to export.`, 'warn'); return; }
            const name = exportFileName(group, all);
            const text = rowsToPropertiesFile(selected, exportHeader(group, all));
            try {
                if (saveFile) await saveFile(name, 'text/plain', text);
                else downloadFile(name, text, 'text/plain');
                toast(`Exported ${selected.length} ${selected.length === 1 ? 'entry' : 'entries'} from "${label}"`);
            } catch (e) {
                if (e && e.name === 'AbortError') return;
                toast(`Export failed: ${e.message || e}`, 'error');
            }
        }

        // Exports every group that has entries (and the ungrouped entries) to its own
        // .cmgroup file, unsaved edits included. Browsers that can write into a folder
        // (Chrome, Edge) get the files in a folder the user picks; others get one .zip
        // with the files inside.
        async function exportAllGroups() {
            const { rows: current, groups: currentGroups } = stateRef.current;
            const files = allGroupFiles(currentGroups, current);
            if (!files.length) { toast('There are no entries to export.', 'warn'); return; }
            const entries = files.reduce((n, f) => n + f.count, 0);
            const summary = `Exported ${files.length} ${files.length === 1 ? 'file' : 'files'} (${entries} ${entries === 1 ? 'entry' : 'entries'})`;
            if (typeof window !== 'undefined' && typeof window.showDirectoryPicker === 'function') {
                let dir = null;
                try {
                    dir = await window.showDirectoryPicker({ id: 'configmapgroups', mode: 'readwrite' });
                } catch (e) {
                    if (e && e.name === 'AbortError') return;
                    dir = null; // not allowed here (for example in a frame): fall back to a .zip
                }
                if (dir) {
                    try {
                        const existing = [];
                        for (const f of files) {
                            try { await dir.getFileHandle(f.name); existing.push(f.name); } catch (e) { /* not there yet */ }
                        }
                        if (existing.length && !(await confirmDialog('Export all groups',
                            `${existing.length} of the ${files.length} files already exist in ${dir.name} and will be overwritten: ${existing.join(', ')}. Continue?`,
                            { okLabel: 'Overwrite', danger: true }))) return;
                        for (const f of files) {
                            const handle = await dir.getFileHandle(f.name, { create: true });
                            const writable = await handle.createWritable();
                            await writable.write(f.text);
                            await writable.close();
                        }
                        toast(`${summary} to ${dir.name}`);
                    } catch (e) {
                        toast(`Export failed: ${e.message || e}`, 'error');
                    }
                    return;
                }
            }
            try {
                const blob = new Blob([zipFiles(files)], { type: 'application/zip' });
                const url = URL.createObjectURL(blob);
                const a = document.createElement('a');
                a.href = url;
                a.download = 'configmap-groups.zip';
                document.body.appendChild(a);
                a.click();
                a.remove();
                setTimeout(() => URL.revokeObjectURL(url), 60000);
                toast(`${summary} in configmap-groups.zip`);
            } catch (e) {
                toast(`Export failed: ${e.message || e}`, 'error');
            }
        }

        // Merges a .properties file (an Export Group file or any configuration map
        // export) into one group: keys that exist get the file's value and comment
        // and move to the group, new keys are added. Other entries are left alone.
        // A dialog shows what would happen to each entry before anything is changed.
        // Nothing is stored until Save.
        async function importIntoGroup(id) {
            if (!mayEditEntries()) return;
            if (!pickFile) { toast('This version of the web administrator cannot open files.', 'error'); return; }
            let file;
            try { file = await pickFile('.' + GROUP_FILE_EXTENSION + ',.properties'); } catch (e) { toast(`Could not read the file: ${e.message || e}`, 'error'); return; }
            if (!file) return;
            let parsed;
            try { parsed = parsePropertiesFile(file.content); } catch (e) { toast(`Could not read ${file.name}: ${e.message || e}`, 'error'); return; }
            const incoming = parsed.rows.filter(r => r.key.trim() !== '');
            if (!incoming.length) { toast(`${file.name} has no entries to import.`, 'warn'); return; }

            const { rows: current, groups: currentGroups } = stateRef.current;
            const named = groupFromHeader(parsed.header);
            const namedExisting = named && currentGroups.find(g => g.toLowerCase() === named.toLowerCase());
            const NEW = '\u0000new';
            const options = [];
            if (named && !namedExisting) options.push({ value: NEW, label: `New group: ${named}` });
            options.push({ value: NONE, label: UNGROUPED });
            currentGroups.forEach(g => options.push({ value: g, label: g }));
            const initial = named ? (namedExisting || NEW) : (id !== ALL && id !== NONE && currentGroups.includes(id) ? id : NONE);
            const n = incoming.length;
            const message = `Import ${n} ${n === 1 ? 'entry' : 'entries'} from ${file.name}.`
                + (parsed.skippedIncludes ? ` ${parsed.skippedIncludes} include ${parsed.skippedIncludes === 1 ? 'line was' : 'lines were'} ignored: Import into Group doesn't load other files.` : '');
            const targetOf = option => (option === NEW ? named : option === NONE ? null : option);
            const planFor = option => importPlan(current, incoming, targetOf(option));
            const choice = await importDialog(message, options, initial, showValuesRef.current, planFor);
            if (choice === null || choice === undefined) return;
            const target = targetOf(choice);
            const plan = planFor(choice);
            if (plan.empty) { toast(`Every entry in ${file.name} is already the same here, so nothing was changed.`); return; }

            const byKey = new Map(incoming.map(r => [r.key, r]));
            setRows(rs => {
                const next = rs.map(r => {
                    const imp = byKey.get(r.key);
                    if (!imp) return r;
                    byKey.delete(r.key);
                    return { ...r, value: imp.value, comment: imp.comment, group: target };
                });
                for (const imp of byKey.values()) {
                    next.push({ _id: nextId++, key: imp.key, value: imp.value, comment: imp.comment, group: target, propKey: null, prop: null });
                }
                return next;
            });
            if (choice === NEW) setGroups(g => (g.includes(named) ? g : [...g, named]));
            setSelectedGroup(target === null ? NONE : target);
            setChecked(new Set());
            setFilter('');
            dirty();
            toast(`Imported ${file.name} into "${target === null ? UNGROUPED : target}": ${plan.summary}. Click Save to store the changes.`);
        }

        function moveGroup(name, delta) {
            if (!mayEdit()) return;
            setGroups(g => {
                const i = g.indexOf(name);
                const j = i + delta;
                if (i < 0 || j < 0 || j >= g.length) return g;
                const next = [...g];
                [next[i], next[j]] = [next[j], next[i]];
                return next;
            });
            dirty();
        }

        // ---------------------------------------------------------------- entries

        // Changing the group only changes the layout; the other fields change the map.
        const updateRow = (id, patch) => { if (!(Object.keys(patch).every(k => k === 'group') ? mayEdit() : mayEditEntries())) return; setRows(rs => rs.map(r => (r._id === id ? { ...r, ...patch } : r))); dirty(); };

        function moveRows(ids, group) {
            if (!mayEdit()) return;
            const set = new Set(ids);
            setRows(rs => rs.map(r => (set.has(r._id) ? { ...r, group } : r)));
            setChecked(new Set());
            dirty();
        }

        function addEntry() {
            if (!mayEditEntries()) return;
            const group = selectedGroup !== ALL && selectedGroup !== NONE ? selectedGroup : null;
            setRows(rs => [...rs, { _id: nextId++, key: '', value: '', comment: '', group, propKey: null, prop: null }]);
            setFilter('');
            dirty();
        }

        function removeChecked() {
            if (!mayEditEntries()) return;
            if (!checked.size) { toast('Select one or more entries to remove.', 'warn'); return; }
            setRows(rs => rs.filter(r => !checked.has(r._id)));
            setChecked(new Set());
            dirty();
        }

        const inGroup = (r, g) => (g === ALL ? true : g === NONE ? !r.group : r.group === g);
        const f = filter.trim().toLowerCase();
        const visible = rows.filter(r => inGroup(r, selectedGroup)
            && (!f || r.key.toLowerCase().includes(f) || r.comment.toLowerCase().includes(f) || r.key === ''));
        const count = g => rows.filter(r => inGroup(r, g)).length;

        if (phase === 'loading') return h('div', { className: 'loading-block' }, h('div', { className: 'spinner' }), 'Loading…');
        if (phase === 'error') return h('div', { className: 'panel' }, h('div', { className: 'panel-body' }, `Could not load the configuration map: ${error}`));

        // ---------------------------------------------------------------- render

        const groupItem = (id, label, isGroup) => h('li', {
            key: id,
            onClick: () => { setSelectedGroup(id); setChecked(new Set()); },
            onDragOver: e => { if (id !== ALL && e.dataTransfer.types.includes(DRAG_MIME)) { e.preventDefault(); setDropTarget(id); } },
            onDragLeave: () => setDropTarget(t => (t === id ? null : t)),
            onDrop: e => {
                e.preventDefault();
                setDropTarget(null);
                const ids = JSON.parse(e.dataTransfer.getData(DRAG_MIME) || '[]');
                moveRows(ids, id === NONE ? null : id);
            },
            style: {
                display: 'flex', alignItems: 'center', gap: 6, padding: '5px 8px', cursor: 'pointer', borderRadius: 4,
                fontStyle: isGroup ? 'normal' : 'italic',
                background: dropTarget === id ? 'var(--accent-soft, rgba(80,140,220,.25))' : selectedGroup === id ? 'var(--bg3, rgba(80,140,220,.15))' : 'transparent',
                outline: dropTarget === id ? '1px dashed currentColor' : 'none'
            }
        },
        isGroup ? h('span', { style: { color: '#d9a400', flex: 'none' } }, '●') : null,
        h('span', { title: label, style: { flex: 1, minWidth: 0, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' } }, label),
        h('span', { className: 'hint', style: { margin: 0, flex: 'none' } }, String(count(id))));

        // Group actions work on the selected group, so each row stays one line.
        const groupSelected = groups.includes(selectedGroup);
        const groupIndex = groups.indexOf(selectedGroup);
        const toolButton = (title, label, onClick, enabled, extra = {}) => h('button', {
            className: 'btn' + (extra.danger ? ' btn-danger' : ''), title, disabled: !enabled, onClick,
            style: { padding: '0 6px', minWidth: 24 }
        }, label);
        const groupTools = h('span', { className: 'panel-tools' },
            toolButton('New group', '+', newGroup, canEdit),
            toolButton('Move the selected group up', '▲', () => moveGroup(selectedGroup, -1), canEdit && groupSelected && groupIndex > 0),
            toolButton('Move the selected group down', '▼', () => moveGroup(selectedGroup, 1), canEdit && groupSelected && groupIndex < groups.length - 1),
            toolButton('Rename the selected group', '✎', () => renameGroup(selectedGroup), canEdit && groupSelected),
            toolButton('Delete the selected group (its entries become ungrouped)', '✕', () => deleteGroup(selectedGroup), canEdit && groupSelected, { danger: true }),
            toolButton('Export all groups, each to its own .cmgroup file', '⤓', exportAllGroups, phase === 'ready'));

        const groupPanel = h('div', {
            className: 'panel',
            style: {
                flex: '1 1 240px', minWidth: 200, margin: 0, display: 'flex', flexDirection: 'column',
                position: 'sticky', top: 0, maxHeight: 'calc(100vh - 140px)'
            }
        },
            h('div', { className: 'panel-header' }, 'Groups', groupTools),
            h('div', { className: 'panel-body', style: { flex: 1, minHeight: 0, overflow: 'auto', padding: 6 } },
                h('ul', { style: { listStyle: 'none', margin: 0, padding: 0 } },
                    groupItem(ALL, 'All entries', false),
                    groupItem(NONE, UNGROUPED, false),
                    groups.map(g => groupItem(g, g, true))),
                h('div', { className: 'hint', style: { padding: '6px 8px 2px' } }, 'Drag entries onto a group to move them.')));

        const allVisibleChecked = visible.length > 0 && visible.every(r => checked.has(r._id));
        const toggleAll = () => setChecked(allVisibleChecked ? new Set() : new Set(visible.map(r => r._id)));
        const toggle = id => setChecked(c => { const n = new Set(c); if (n.has(id)) n.delete(id); else n.add(id); return n; });

        const groupSelect = (value, onChange) => h('select', { value: value || '', disabled: !canEdit, onChange: e => onChange(e.target.value || null) },
            h('option', { value: '' }, UNGROUPED),
            groups.map(g => h('option', { key: g, value: g }, g)));

        const table = h('table', { className: 'dt', style: { width: '100%' } },
            h('thead', null, h('tr', null,
                h('th', { style: { width: 28 } }, h('input', { type: 'checkbox', checked: allVisibleChecked, onChange: toggleAll })),
                h('th', null, 'Key'), h('th', null, 'Value'), h('th', null, 'Comment'), h('th', { style: { width: 180 } }, 'Group'))),
            h('tbody', null, visible.map(r => h('tr', {
                key: r._id,
                draggable: canEdit,
                onDragStart: e => {
                    const ids = checked.has(r._id) ? [...checked] : [r._id];
                    e.dataTransfer.setData(DRAG_MIME, JSON.stringify(ids));
                    e.dataTransfer.effectAllowed = 'move';
                }
            },
            h('td', null, h('input', { type: 'checkbox', checked: checked.has(r._id), onChange: () => toggle(r._id) })),
            h('td', null, h('input', { type: 'text', className: 'mono', value: r.key, placeholder: 'key', readOnly: !canEditEntries, style: { width: '100%' }, onChange: e => updateRow(r._id, { key: e.target.value }) })),
            h('td', null, h('input', { type: showValues ? 'text' : 'password', value: r.value, readOnly: !canEditEntries, style: { width: '100%' }, autoComplete: 'off', onChange: e => updateRow(r._id, { value: e.target.value }) })),
            h('td', null, h('input', { type: 'text', value: r.comment, readOnly: !canEditEntries, style: { width: '100%' }, onChange: e => updateRow(r._id, { comment: e.target.value }) })),
            h('td', null, groupSelect(r.group, g => updateRow(r._id, { group: g })))))));

        const moveSelect = h('select', {
            value: '',
            disabled: !checked.size || !canEdit,
            onChange: e => { if (e.target.value) moveRows([...checked], e.target.value === NONE ? null : e.target.value); }
        },
        h('option', { value: '' }, checked.size ? `Move ${checked.size} selected to…` : 'Move selected to…'),
        h('option', { value: NONE }, UNGROUPED),
        groups.map(g => h('option', { key: g, value: g }, g)));

        const entryPanel = h('div', { className: 'panel', style: { flex: '999 1 520px', minWidth: 0, margin: 0, display: 'flex', flexDirection: 'column' } },
            h('div', { className: 'panel-header' },
                selectedGroup === ALL ? 'All entries' : selectedGroup === NONE ? UNGROUPED : selectedGroup),
            h('div', { className: 'panel-body', style: { flex: 1, overflow: 'auto' } },
                h('div', { style: { display: 'flex', gap: 8, alignItems: 'center', marginBottom: 8, flexWrap: 'wrap' } },
                    h('input', { type: 'search', placeholder: 'Filter by key or comment', value: filter, onChange: e => setFilter(e.target.value), style: { flex: 1, minWidth: 180 } }),
                    h('label', { style: { display: 'flex', gap: 4, alignItems: 'center' } },
                        h('input', { type: 'checkbox', checked: showValues, onChange: e => setShowValues(e.target.checked) }), 'Show values'),
                    h('button', { className: 'btn', onClick: addEntry, disabled: !canEditEntries }, '+ Add'),
                    h('button', { className: 'btn', onClick: removeChecked, disabled: !checked.size || !canEditEntries }, 'Remove'),
                    h('button', { className: 'btn', title: 'Give the ticked entry another key, and show the places that use the old one', onClick: renameKey, disabled: checked.size !== 1 || busy || !canEditEntries }, 'Rename key'),
                    h('button', { className: 'btn', title: 'Show the channels, scripts, code templates and alerts that use the ticked entries', onClick: showUsages, disabled: !checked.size || busy || !canShowUsages }, 'Where used'),
                    h('button', { className: 'btn', title: "Check all entries: show keys that are used but don't exist, and entries that nothing seems to use", onClick: checkEntries, disabled: busy || !canCheckEntries }, 'Missing / unused'),
                    h('button', { className: 'btn', title: 'Show who changed which entry and when, and restore an old value. With one entry ticked, its changes are shown first', onClick: showHistory, disabled: busy || !canShowHistory }, 'History'),
                    h('button', { className: 'btn', title: 'Import a .cmgroup or .properties file into this group', disabled: !canEditEntries, onClick: () => importIntoGroup(selectedGroup) }, 'Import'),
                    h('button', { className: 'btn', title: 'Export the entries shown in this group to a .cmgroup file', onClick: () => exportGroup(selectedGroup) }, 'Export'),
                    moveSelect),
                table,
                visible.length === 0 ? h('div', { className: 'hint', style: { padding: 12 } }, 'No entries here.') : null));

        // Row layout set explicitly: the web admin's own classes (.view) stack children in a column.
        return h('div', { style: { display: 'flex', flexDirection: 'row', flexWrap: 'wrap', gap: 12, alignItems: 'flex-start' } }, groupPanel, entryPanel);
    }

    platform.registerSettingsPanel({ id: 'configmapgroups', label: TAB_LABEL, component: ConfigMapGroupsPanel });
}
