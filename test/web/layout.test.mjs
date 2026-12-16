// Node tests for the web panel's helpers and a render smoke test.
// Run: node test/web/layout.test.mjs
import assert from 'node:assert/strict';
import {
    rowsToPropertiesFile, exportHeader, propsToObject, layoutFromProps, layoutToProps, mapToRows, rowsToMap, validateRows, fingerprint, isValidGroupName,
    parsePropertiesFile, groupFromHeader, GROUP_FILE_MARKER, isGroupFile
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
    // Leading spaces of a value are separator whitespace in .properties (same as the built-in export).
    assert.deepEqual(parsed.rows, sortedIn.map(r => ({ ...r, value: r.value.replace(/^\s+/, '') })), 'export -> import round trip');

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

console.log('All web panel checks passed.');
