// Node tests for the web panel's helpers and a render smoke test.
// Run: node test/web/layout.test.mjs
import assert from 'node:assert/strict';
import {
    rowsToPropertiesFile, exportHeader, propsToObject, layoutFromProps, layoutToProps, mapToRows, rowsToMap, validateRows, fingerprint, isValidGroupName,
    parsePropertiesFile, groupFromHeader, GROUP_FILE_MARKER, isGroupFile,
    readLayoutLenient, layoutFingerprint, changedElsewhereWarning, exportFileName, uniqueFileNames, allGroupFiles, zipFiles, importPlan, usageReport, checkReport,
    renameProblem, renameHint, renameConsequences,
    historyReport, filterHistory, restorePlan, historyShorterWarning, HISTORY_UNKNOWN, HISTORY_OFF
} from '../../web-src/layout.js';

const CP = 'com.mirth.connect.util.ConfigurationProperty';

// Plugin properties exactly as the engine returns them as JSON (also what the Swing tab writes).
const rawProps = { property: [
    { '@name': 'assignments', $: '{"db_host":"Database","db_port":"Database","hl7_adt_port":"HL7 ports","gone":"Missing"}' },
    { '@name': 'groups', $: '["Database","HL7 ports"]' },
    { '@name': 'layoutVersion', $: 1 }
] };
const props = propsToObject(rawProps);
assert.equal(props.layoutVersion, '1');
const layout = layoutFromProps(props);
assert.deepEqual(layout.groups, ['Database', 'HL7 ports']);
assert.deepEqual(layout.assignments, { db_host: 'Database', db_port: 'Database', hl7_adt_port: 'HL7 ports' });

// A single property arrives as a bare object, not a list.
assert.deepEqual(propsToObject({ property: { '@name': 'groups', $: '["A"]' } }), { groups: '["A"]' });
assert.deepEqual(layoutFromProps(propsToObject(null)), { groups: [], assignments: {} });
assert.throws(() => layoutFromProps({ groups: 'not json' }), /could not be read/);

// Configuration map as the engine returns it as JSON (numbers come back unquoted, null comments).
const rawMap = { map: { entry: [
    { string: 'smtp_server', [CP]: { value: 'mail.local', comment: null } },
    { string: 'db_port', [CP]: { value: 1433, comment: null } },
    { string: 'db_host', [CP]: { value: 'sql01', comment: 'Main DB' } },
    { string: 'hl7_adt_port', [CP]: { value: 6662, comment: 'ADT inbound' } }
] } };
const rows = mapToRows(rawMap, layout.assignments);
assert.deepEqual(rows.map(r => r.key), ['db_host', 'db_port', 'hl7_adt_port', 'smtp_server']);
assert.equal(rows[1].value, '1433');
assert.equal(rows[3].comment, '');
assert.equal(rows[3].group, null);
assert.equal(rows[2].group, 'HL7 ports');

// A single-entry map arrives as a bare object.
assert.equal(mapToRows({ map: { entry: { string: 'k', [CP]: { value: 'v' } } } }, {}).length, 1);

const body = rowsToMap(rows);
assert.equal(body.entry.length, 4);
assert.deepEqual(body.entry[0], { string: 'db_host', [CP]: { value: 'sql01', comment: 'Main DB' } });

const out = layoutToProps(layout.groups, [...rows, { key: '', group: 'Database' }]);
const outProps = propsToObject(out);
assert.deepEqual(JSON.parse(outProps.assignments), { db_host: 'Database', db_port: 'Database', hl7_adt_port: 'HL7 ports' });
assert.deepEqual(JSON.parse(outProps.groups), ['Database', 'HL7 ports']);

assert.equal(validateRows(rows), null);
assert.match(validateRows([...rows, { key: '', value: 'x', comment: '' }]), /Blank keys/);
assert.match(validateRows([...rows, { key: 'db_host', value: '', comment: '' }]), /more than once: db_host/);

// Null and blank comments count as the same, so a server round trip doesn't look like a change.
assert.equal(fingerprint(rows), fingerprint(mapToRows(rawMap, {}).reverse()));
assert.notEqual(fingerprint(rows), fingerprint([...rows, { key: 'new', value: '', comment: '' }]));

assert.ok(isValidGroupName('Database'));
assert.ok(!isValidGroupName(' padded'));
assert.ok(!isValidGroupName('(ungrouped)'));

// Export: the same format and escaping as the built-in Export Map (Commons Configuration).
const file = rowsToPropertiesFile([
    { key: 'path', value: 'C:\\data\\in', comment: '' },
    { key: 'db_host', value: 'sql01', comment: 'Main DB' },
    { key: 'key with=colon:', value: 'caf\u00e9', comment: 'two\nlines' },
    { key: '', value: '', comment: '' }
], exportHeader('Database', false));
assert.equal(file, [
    '# Configuration map group: Database',
    '# Exported by the Configuration Map Groups plugin.',
    '# Import this file with Import into Group in the Config Map Groups tab. The built-in Import Map refuses it.',
    '',
    `include = ${GROUP_FILE_MARKER}`,
    '',
    '# Main DB',
    'db_host = sql01',
    '# two',
    '# lines',
    'key\\ with\\=colon\\: = caf\\u00E9',
    'path = C:\\\\data\\\\in',
    ''
].join('\n'));
assert.match(exportHeader(null, false), /^Ungrouped/);
assert.match(exportHeader(null, true), /^All configuration map entries/);

// Import preview: the same cases and wording as the Java test (ImportPlan).
const planRows = [
    { key: 'same', value: '1', comment: 'c', group: 'A' },
    { key: 'moves', value: '1', comment: '', group: null },
    { key: 'value', value: 'old', comment: 'c', group: 'A' },
    { key: 'comment', value: '1', comment: 'old', group: 'A' },
    { key: 'both', value: 'old', comment: 'old', group: 'B' },
    { key: 'blank', value: '', comment: ' ', group: 'A' }
];
const plan = importPlan(planRows, [
    { key: 'same', value: '1', comment: 'c' },
    { key: 'moves', value: '1', comment: '' },
    { key: 'value', value: 'new', comment: 'c' },
    { key: 'comment', value: '1', comment: 'new' },
    { key: 'both', value: 'new', comment: 'new' },
    { key: 'blank', value: '', comment: '' },
    { key: 'added', value: '1', comment: '' }
], 'A');
assert.deepEqual(plan.changes.map(c => `${c.key}: ${c.description}`), [
    'added: New', 'value: Value changed', 'comment: Comment changed', 'both: Value and comment changed, moves from B',
    'moves: Moves from (Ungrouped)', 'same: No change', 'blank: No change'
]);
assert.equal(plan.summary, '1 new, 3 changed, 1 moved, 2 unchanged');
assert.equal(plan.empty, false);
const sameOnly = [{ key: 'same', value: '1', comment: 'c' }];
assert.equal(importPlan(planRows, sameOnly, 'A').empty, true);
assert.equal(importPlan(planRows, sameOnly, null).summary, '1 moved');

// ---------------------------------------------------------------- render smoke test
// A stand-in for platform.React: runs the component once with hooks replaced by
// plain values, so every element-building path executes without a browser.
let registered;
let stateOverrides;
let stateIndex;
const fakeReact = {
    createElement: (type, props, ...children) => ({ type, props: props || {}, children: children.flat(Infinity) }),
    useState: init => {
        const i = stateIndex++;
        const v = i in stateOverrides ? stateOverrides[i] : (typeof init === 'function' ? init() : init);
        return [v, () => {}];
    },
    useEffect: () => {},
    useRef: v => ({ current: v })
};
const platform = {
    React: fakeReact,
    api: {},
    ui: { taskButton: () => null, toast: () => {}, confirmDialog: async () => true, promptDialog: async () => null },
    registerSettingsPanel: p => { registered = p; }
};
const { register } = await import('../../webadmin/web/plugin.js');
register(platform);
assert.equal(registered.label, 'Config Map Groups');

const noop = () => {};
const ctx = { setTasks: noop, setSave: noop, markDirty: noop, markClean: noop };
const texts = node => (node && typeof node === 'object' ? (node.children || []).flatMap(texts) : node === null || node === undefined || node === false ? [] : [String(node)]);

// State order in the component: rows, groups, selectedGroup, checked, filter, showValues, phase, ...
stateIndex = 0;
stateOverrides = { 0: rows.map((r, i) => ({ ...r, _id: i + 1 })), 1: layout.groups, 6: 'ready' };
let tree = registered.component(ctx);
let all = texts(tree);
assert.ok(all.includes('All entries') && all.includes('Database') && all.includes('HL7 ports'), 'group list renders');
const countRows = node => (node && typeof node === 'object' ? (node.type === 'tr' && node.props.draggable ? 1 : 0) + (node.children || []).reduce((n, c) => n + countRows(c), 0) : 0);
assert.equal(countRows(tree), 4, 'all entries shown');

stateIndex = 0;
stateOverrides = { 0: stateOverrides[0], 1: layout.groups, 2: 'Database', 6: 'ready' };
assert.equal(countRows(registered.component(ctx)), 2, 'group filter applies');

// A role without "Save Config Map Groups": no New group button, inputs read-only, rows not draggable.
platform.checkTask = (group, task) => !(group === 'settings_Config Map Groups' && task === 'doSave');
stateIndex = 0;
stateOverrides = { 0: rows.map((r, i) => ({ ...r, _id: i + 1 })), 1: layout.groups, 6: 'ready' };
tree = registered.component(ctx);
assert.ok(!texts(tree).includes('+ New group'), 'no New group without save permission');
const find = (node, pred, out = []) => { if (node && typeof node === 'object') { if (pred(node)) out.push(node); (node.children || []).forEach(c => find(c, pred, out)); } return out; };
assert.ok(find(tree, n => n.type === 'tr' && n.props && n.props.draggable === true).length === 0, 'rows not draggable');
assert.ok(find(tree, n => n.type === 'input' && n.props && n.props.className === 'mono').every(n => n.props.readOnly), 'keys read-only');

// A role with "Save Config Map Groups" but without Edit Configuration Map: it can still move
// entries between groups, but keys, values and comments are read-only.
platform.checkTask = (group, task) => !(group === 'settings_Configuration Map' && task === 'doSave');
stateIndex = 0;
stateOverrides = { 0: rows.map((r, i) => ({ ...r, _id: i + 1 })), 1: layout.groups, 6: 'ready' };
tree = registered.component(ctx);
assert.equal(countRows(tree), 4, 'rows draggable with group permission only');
assert.ok(find(tree, n => n.type === 'input' && n.props && n.props.className === 'mono').every(n => n.props.readOnly), 'keys read-only without Edit Configuration Map');
assert.ok(find(tree, n => n.type === 'select' && n.props && n.props.value !== undefined && n.props.disabled === false).length > 0, 'group drop-downs enabled');
assert.ok(find(tree, n => n.type === 'button' && n.children.includes('+ Add')).every(n => n.props.disabled), 'Add disabled');
delete platform.checkTask;

stateIndex = 0;
stateOverrides = { 6: 'loading' };
assert.ok(texts(registered.component(ctx)).includes('Loading…'));

// ---- import: .properties reader
{
    const rowsIn = [
        { key: 'db host', value: ' jdbc:x=1;y:2 ', comment: 'line one\nline two' },
        { key: 'näme', value: 'Grüße\ttab\\back\nnew', comment: '' },
        { key: 'k=v:w', value: '#not comment', comment: 'ünïcode comment' }
    ];
    const file = rowsToPropertiesFile(rowsIn, exportHeader('Data base', false));
    const parsed = parsePropertiesFile(file);
    assert.equal(groupFromHeader(parsed.header), 'Data base', 'header names the group');
    assert.ok(isGroupFile(file), 'export is a group file');
    assert.ok(!parsed.rows.some(r => r.key === 'include'), 'marker line is not an entry');
    assert.ok(!isGroupFile('include = other.properties\na=1'), 'other includes are not group files');
    const sortedIn = rowsIn.slice().sort((a, b) => a.key.toLowerCase().localeCompare(b.key.toLowerCase()));
    assert.deepEqual(parsed.rows, sortedIn, 'export -> import round trip');
    assert.equal(parsed.skippedIncludes, 0, 'the marker line is not counted as an include');

    // Keys starting with # or !, leading spaces in values, and lone carriage returns in comments.
    const tricky = [
        { key: '!bang', value: 'b', comment: '' },
        { key: '#secret', value: 'a', comment: '' },
        { key: 'ok', value: 'x', comment: 'line1\rline2' },
        { key: 'pad', value: '  leading', comment: '' }
    ];
    const back = parsePropertiesFile(rowsToPropertiesFile(tricky, null)).rows;
    assert.deepEqual(back, tricky.map(r => ({ ...r, comment: r.comment.replace('\r', '\n') })), 'tricky round trip');

    // Include lines in a plain .properties file are skipped, not followed.
    const inc = parsePropertiesFile('# h\n\ninclude = C:/secret.properties\nincludeoptional=/etc/x\na = 1\n');
    assert.deepEqual(inc.rows, [{ key: 'a', value: '1', comment: '' }]);
    assert.equal(inc.skippedIncludes, 2);
    assert.equal(inc.header, 'h');

    const p2 = parsePropertiesFile('! just one comment\nkey1:value1\n  key2   value2 \\\n    continued\nkey3\nkey1=again\n\n# trailing\n');
    assert.equal(p2.header, null);
    assert.deepEqual(p2.rows, [
        { key: 'key2', value: 'value2 continued', comment: '' },
        { key: 'key3', value: '', comment: '' },
        { key: 'key1', value: 'again', comment: '' }
    ]);
    assert.equal(parsePropertiesFile('#h1\n#h2\n\n#c\na=\\u00e9').header, 'h1\nh2');
    assert.deepEqual(parsePropertiesFile('#h1\n\n#c\na=\\u00e9').rows, [{ key: 'a', value: 'é', comment: 'c' }]);
    assert.deepEqual(parsePropertiesFile('\uFEFF#c\r\na = b\r\n').rows, [{ key: 'a', value: 'b', comment: 'c' }]);
    assert.equal(groupFromHeader('All configuration map entries'), null);
    assert.equal(groupFromHeader(null), null);
}

// ---- where used: the same cases and wording as the Java test (UsageReport)
{
    const use = (key, more) => ({ key, type: 'Channel', name: 'ADT', enabled: true, location: 'Source', line: 0, text: '${' + key + '}', otherMaps: false, ...more });
    const report = usageReport(['b', 'a'], JSON.stringify({
        usages: [use('a', { line: 3 }), use('a', { enabled: false, otherMaps: true }), use('a', { location: '', line: 2 })],
        unresolved: [use(undefined, { text: '$cfg(name)' })], hiddenChannels: true, notRead: ['X']
    }));
    assert.equal(report.summary, '1 of 2 entries are used, in 3 places.');
    assert.deepEqual(report.rows.map(r => `${r.key}|${r.type}|${r.location}`), ['a|Channel|Source, line 3', 'a|Channel|Source (disabled)', 'a|Channel|Line 2', 'b|Not found|']);
    assert.equal(report.unresolved.length, 1);
    assert.equal(report.otherMaps, true);
    assert.equal(report.warnings.length, 2);
    assert.equal(usageReport(['b'], {}).summary, '"b" was not found anywhere.');
    assert.equal(usageReport(['b', 'c'], {}).summary, 'None of the 2 entries were found.');
    const mixed = usageReport(['a'], { usages: [use('a', { line: 4, through: 'isOn' }), use('a', { pattern: 'a*' })] });
    assert.equal(mixed.summary, '"a" is used in 1 place, and possibly in 1 more.');
    assert.deepEqual(mixed.rows.map(r => r.location), ['Source, line 4, through isOn()', 'Source (possible: a*)']);
    assert.equal(mixed.possible, true);
    assert.equal(usageReport(['a'], { usages: [use('a', { pattern: 'a*' })] }).summary, '"a" is possibly used in 1 place.');
    assert.equal(usageReport(['a', 'b'], { usages: [use('a', { pattern: 'a*' })] }).summary, '1 of 2 entries are used, in 1 place (1 possible).');
    assert.equal(usageReport(['a'], { usages: [use('a')] }).summary, '"a" is used in 1 place.');
}

// ---- missing and unused: the same cases and wording as the Java test (CheckReport)
{
    const groups = new Map([['a', 'G'], ['b', '(Ungrouped)'], ['c', 'G'], ['d_1', 'G']]);
    const at = (key, more) => ({ key, type: 'Channel', name: 'ADT', enabled: true, location: 'Source', line: 0, text: key, otherMaps: false, ...more });
    const report = checkReport(groups, JSON.stringify({
        missing: [at('x'), at('x', { enabled: false }), at('site_*', { pattern: 'site_*' }), at('y', { otherMaps: true })],
        unused: [{ key: 'a', found: 'nowhere' }, { key: 'b', found: 'comment' }, { key: 'c', found: 'disabled' }, { key: 'd_1', found: 'possible', pattern: 'd_*' }],
        unresolved: [at(undefined)], notRead: ['X']
    }));
    assert.equal(report.summary, 'Checked 4 entries: 2 missing, 1 possibly missing and 4 possibly unused.');
    assert.deepEqual(report.missing.map(r => `${r.key}|${r.location}`), ['x|Source', 'x|Source (disabled)', 'site_*|Source']);
    assert.deepEqual(report.unused.map(r => `${r.key}|${r.group}|${r.found}`), ['a|G|Not found', 'b|(Ungrouped)|Only in a comment', 'c|G|Only in disabled parts', 'd_1|G|Only possibly used: d_*']);
    assert.equal(report.part, true);
    assert.equal(report.warnings.length, 1);
    assert.equal(report.unresolved.length, 1);
    assert.equal(checkReport(new Map([['a', 'G']]), {}).summary, 'Checked 1 entry: nothing is missing, and every entry is used.');
}

// ---- rename a key: the same cases and wording as the Java test (KeyRename)
{
    const others = ['db_host', '', 'Port'];
    assert.equal(renameProblem('db_server', others), null);
    assert.equal(renameProblem(' ', others), 'Enter a key.');
    assert.equal(renameProblem('db_host', others), 'An entry with the key "db_host" already exists.');
    assert.equal(renameProblem('PORT', others), 'The key "Port" already exists and differs only in upper and lower case.');
    assert.equal(renameHint('db-host_2'), null);
    assert.ok(renameHint('db.host') && renameHint('2nd') && renameHint('db host'));
    assert.equal(renameConsequences('a', 'a', false).length, 0);
    assert.equal(renameConsequences('a', 'a', true).length, 2);
    assert.match(renameConsequences('a', 'b', false)[0], /still called "a"/);
}

// ---- layout change detection
{
    assert.equal(layoutFingerprint({ groups: ['A'], assignments: { x: 'A', y: 'A' } }), layoutFingerprint({ groups: ['A'], assignments: { y: 'A', x: 'A' } }), 'assignment order does not matter');
    assert.notEqual(layoutFingerprint({ groups: ['A', 'B'], assignments: {} }), layoutFingerprint({ groups: ['B', 'A'], assignments: {} }), 'group order matters');
    assert.deepEqual(readLayoutLenient({ property: { '@name': 'groups', $: 'broken' } }), { groups: [], assignments: {} });
    assert.equal(layoutFingerprint(readLayoutLenient(layoutToProps(['A'], [{ key: 'x', group: 'A' }]))), layoutFingerprint({ groups: ['A'], assignments: { x: 'A' } }));
    assert.equal(changedElsewhereWarning(false, false), null);
    assert.match(changedElsewhereWarning(false, true), /^The configuration map groups were/);
    assert.match(changedElsewhereWarning(true, false), /^The configuration map was .*Configuration Map tab/);
}

// ---- export all groups
{
    assert.equal(exportFileName('Data base', false), 'configmap-Data_base.cmgroup');
    assert.equal(exportFileName(null, false), 'configmap-ungrouped.cmgroup');
    assert.equal(exportFileName(null, true), 'configuration-map.cmgroup');
    assert.deepEqual(uniqueFileNames(['a.cmgroup', 'A.cmgroup', 'a.cmgroup', 'b.cmgroup']), ['a.cmgroup', 'A-2.cmgroup', 'a-3.cmgroup', 'b.cmgroup']);

    const rs = [
        { key: 'h1', value: '1', comment: '', group: 'HL7 ports' },
        { key: 'd1', value: '2', comment: '', group: 'Data base' },
        { key: 'd2', value: '3', comment: '', group: 'Data_base' },
        { key: 'u1', value: '4', comment: '', group: null },
        { key: '', value: '', comment: '', group: 'HL7 ports' }
    ];
    const files = allGroupFiles(['Data base', 'Data_base', 'HL7 ports', 'Empty'], rs);
    assert.deepEqual(files.map(f => [f.name, f.group, f.count]), [
        ['configmap-Data_base.cmgroup', 'Data base', 1],
        ['configmap-Data_base-2.cmgroup', 'Data_base', 1],
        ['configmap-HL7_ports.cmgroup', 'HL7 ports', 1],
        ['configmap-ungrouped.cmgroup', null, 1]
    ], 'one file per non-empty group, ungrouped last, names unique');
    for (const f of files) {
        const p = parsePropertiesFile(f.text);
        assert.equal(groupFromHeader(p.header), f.group, 'each file names its group');
        assert.ok(isGroupFile(f.text));
    }
    assert.deepEqual(allGroupFiles([], []), []);

    const { writeFileSync, mkdtempSync, readFileSync } = await import('node:fs');
    const { execFileSync } = await import('node:child_process');
    const { tmpdir } = await import('node:os');
    const { join } = await import('node:path');
    const dir = mkdtempSync(join(tmpdir(), 'cmg-zip-'));
    writeFileSync(join(dir, 'all.zip'), zipFiles([{ name: 'ä.cmgroup', text: 'ü = 1\n' }, ...files]));
    try {
        execFileSync('unzip', ['-q', '-t', join(dir, 'all.zip')]);
        execFileSync('unzip', ['-q', '-o', join(dir, 'all.zip'), '-d', join(dir, 'out')]);
        assert.equal(readFileSync(join(dir, 'out', files[2].name), 'utf8'), files[2].text, 'zip holds the files');
        assert.equal(readFileSync(join(dir, 'out', 'ä.cmgroup'), 'utf8'), 'ü = 1\n', 'UTF-8 names and content');
    } catch (e) {
        if (e.code === 'ENOENT') console.log('unzip not installed: zip contents not checked');
        else throw e;
    }
}

// The change history: the same rules and wording as the Swing tab (ConfigMapHistoryTest.java).
{
    const T = time => `T${time}`;
    const report = historyReport(JSON.stringify({
        days: 365, since: 1, trimmed: 0, unreadable: 1,
        changes: [
            { time: 5, user: null, source: 'OFFLINE', key: 'host', old: ['b', ''], new: ['c', 'x'] },
            { time: 4, user: 'jane', source: 'RESTORE', key: 'host', old: ['a', ''], new: ['b', ''] },
            { time: 3, user: 'admin', source: 'SAVE', key: 'password', old: ['s', 'db'], new: null, group: 'Database' },
            { time: 3, user: 'admin', source: 'SAVE', key: 'new', old: null, new: ['', ''] }
        ]
    }), T);
    assert.deepEqual(report.changes.map(c => `${c.time} ${c.who} ${c.key}: ${c.what}`), [
        'T5 Unknown (server was off) host: Value and comment changed',
        'T4 jane (server restore) host: Value changed',
        'T3 admin password: Removed',
        'T3 admin new: Added'
    ]);
    assert.deepEqual(report.notes, [HISTORY_UNKNOWN, "1 change can't be read, because the server's encryption key was replaced."]);
    assert.equal(report.summary(4), '4 changes since T1.');
    assert.equal(report.summary(1), 'Showing 1 of 4 changes since T1.');
    assert.equal(historyReport({ days: 0, changes: [] }, T).summary(0), HISTORY_OFF);
    assert.equal(filterHistory(report.changes, ' HOST ').length, 2);
    assert.equal(filterHistory(report.changes, 'jane').length, 1);
    assert.equal(historyShorterWarning(30, -1), null);
    assert.match(historyShorterWarning(-1, 30), /older than 30 days/);

    const rows = [{ _id: 1, key: 'host', value: 'c', comment: 'x', group: 'Web' }];
    const [offline, , removed] = report.changes;
    assert.deepEqual(restorePlan(rows, ['Web'], offline).row, { _id: 1, key: 'host', value: 'b', comment: '', group: 'Web' });
    assert.match(restorePlan([{ key: 'host', value: 'b', comment: '' }], [], offline).problem, /already has/);
    const added = restorePlan(rows, ['Web', 'Database'], removed);
    assert.ok(added.added);
    assert.equal(added.row.group, 'Database');
    assert.equal(restorePlan(rows, ['Web'], removed).row.group, null, 'the group is gone');
    assert.match(restorePlan([{ key: 'PASSWORD', value: '', comment: '' }], [], removed).problem, /upper and lower case/);
}

console.log('All web panel checks passed.');
