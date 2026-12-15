// SPDX-License-Identifier: MPL-2.0
// Pure helpers shared by the web panel: reading and writing the stored group
// layout and the configuration map. No DOM or React here, so they can be tested
// in Node (see test/web/layout.test.mjs).
//
// The layout is stored exactly as the Swing tab stores it (GroupLayout.java):
// plugin properties "groups" (JSON array of names, in order), "assignments"
// (JSON object key -> group) and "layoutVersion" ("1").

export const PLUGIN_NAME = 'Configuration Map Groups';
export const UNGROUPED = '(Ungrouped)';
export const CONFIGURATION_PROPERTY_CLASS = 'com.mirth.connect.util.ConfigurationProperty';

const asList = v => (v === undefined || v === null ? [] : Array.isArray(v) ? v : [v]);

/** Plugin properties as returned by GET /extensions/{name}/properties -> { name: value }. */
export function propsToObject(raw) {
    const out = {};
    if (!raw || typeof raw !== 'object') return out;
    const root = raw.properties && typeof raw.properties === 'object' ? raw.properties : raw;
    for (const p of asList(root.property)) {
        if (!p || typeof p !== 'object') continue;
        const name = String(p['@name'] ?? p.name ?? '');
        if (name) out[name] = String(p.$ ?? p.value ?? '');
    }
    for (const e of asList(root.entry)) {
        if (!e || typeof e !== 'object') continue;
        const s = asList(e.string);
        if (s.length >= 1) out[String(s[0])] = s.length > 1 ? String(s[1] ?? '') : '';
    }
    return out;
}

export function isValidGroupName(name) {
    return typeof name === 'string' && name.trim() !== '' && name === name.trim() && name.length <= 100
        && name.toLowerCase() !== UNGROUPED.toLowerCase();
}

/** { groups: string[], assignments: {key: group} }. Throws on unreadable JSON. */
export function layoutFromProps(props) {
    const groups = [];
    const assignments = {};
    try {
        if (props.groups && props.groups.trim()) {
            for (const g of JSON.parse(props.groups)) {
                if (isValidGroupName(g) && !groups.includes(g)) groups.push(g);
            }
        }
        if (props.assignments && props.assignments.trim()) {
            const map = JSON.parse(props.assignments);
            for (const [key, group] of Object.entries(map || {})) {
                if (groups.includes(group)) assignments[key] = group;
            }
        }
    } catch (e) {
        throw new Error(`The stored configuration map groups could not be read: ${e.message}`);
    }
    return { groups, assignments };
}

/** Body for PUT /extensions/{name}/properties. Keeps only assignments of existing keys to existing groups. */
export function layoutToProps(groups, rows) {
    const assignments = {};
    for (const r of rows) {
        if (r.key.trim() !== '' && r.group && groups.includes(r.group)) assignments[r.key] = r.group;
    }
    return {
        property: [
            { '@name': 'layoutVersion', $: '1' },
            { '@name': 'groups', $: JSON.stringify(groups) },
            { '@name': 'assignments', $: JSON.stringify(assignments) }
        ]
    };
}

/** Configuration map from GET /server/configurationMap -> rows. */
export function mapToRows(raw, assignments) {
    const rows = [];
    const root = raw && raw.map && typeof raw.map === 'object' ? raw.map : raw;
    for (const entry of asList(root && root.entry)) {
        if (!entry || typeof entry !== 'object') continue;
        const key = String(asList(entry.string)[0] ?? '');
        let propKey = CONFIGURATION_PROPERTY_CLASS;
        let prop = entry[CONFIGURATION_PROPERTY_CLASS];
        if (!prop || typeof prop !== 'object') {
            for (const [k, v] of Object.entries(entry)) {
                if (k !== 'string' && v && typeof v === 'object') { propKey = k; prop = v; break; }
            }
        }
        rows.push({
            key,
            value: prop?.value === null || prop?.value === undefined ? '' : String(prop.value),
            comment: prop?.comment === null || prop?.comment === undefined ? '' : String(prop.comment),
            group: assignments[key] || null,
            propKey,
            prop: prop && typeof prop === 'object' ? prop : null
        });
    }
    rows.sort((a, b) => a.key.toLowerCase().localeCompare(b.key.toLowerCase()));
    return rows;
}

/** Body for PUT /server/configurationMap. Round-trips any extra fields on each property. */
export function rowsToMap(rows) {
    return {
        entry: rows.filter(r => r.key.trim() !== '').map(r => ({
            string: r.key,
            [r.propKey || CONFIGURATION_PROPERTY_CLASS]: { ...(r.prop || {}), value: r.value, comment: r.comment }
        }))
    };
}

/** Problem with the rows that blocks saving, or null. */
export function validateRows(rows) {
    if (rows.some(r => r.key.trim() === '' && (r.value.trim() !== '' || r.comment.trim() !== ''))) {
        return 'Blank keys are not allowed.';
    }
    const seen = new Set();
    const dupes = new Set();
    for (const r of rows) {
        if (r.key.trim() === '') continue;
        if (seen.has(r.key)) dupes.add(r.key);
        seen.add(r.key);
    }
    return dupes.size ? `These keys are used more than once: ${[...dupes].join(', ')}. Give each entry a unique key before saving.` : null;
}

/** Key -> "value\u001fcomment" fingerprint, to tell whether the server's map changed since it was loaded. */
export function fingerprint(rows) {
    const norm = s => (s === null || s === undefined || String(s).trim() === '' ? '' : String(s));
    return JSON.stringify(rows.filter(r => r.key.trim() !== '').map(r => [r.key, norm(r.value), norm(r.comment)])
        .sort((a, b) => (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0)));
}

/**
 * A .properties file with the given rows, in the format of the built-in Export Map
 * (key sorted, each entry's comment as # lines above it), escaped the same way
 * Apache Commons Configuration writes it: non-ASCII characters in keys and values
 * become \uXXXX escapes; comments are written as they are.
 */
export function rowsToPropertiesFile(rows, header) {
    const hex = c => '\\u' + c.charCodeAt(0).toString(16).toUpperCase().padStart(4, '0');
    const esc = (s, isKey) => {
        let out = '';
        for (let i = 0; i < s.length; i++) {
            const c = s[i];
            if (c === '\\') out += '\\\\';
            else if (c === '\n') out += '\\n';
            else if (c === '\r') out += '\\r';
            else if (c === '\t') out += '\\t';
            else if (c === '\f') out += '\\f';
            else if (isKey && (c === ' ' || c === '=' || c === ':')) out += '\\' + c;
            else if (c < ' ' || c > '~') out += hex(c);
            else out += c;
        }
        return out;
    };
    const comment = text => String(text).split(/\r?\n/).map(l => '# ' + l).join('\n');
    const sorted = rows.filter(r => r.key.trim() !== '')
        .slice().sort((a, b) => a.key.toLowerCase().localeCompare(b.key.toLowerCase()));
    const lines = [];
    if (header) lines.push(comment(header), '');
    for (const r of sorted) {
        if (r.comment && r.comment.trim() !== '') lines.push(comment(r.comment));
        lines.push(`${esc(r.key, true)} = ${esc(r.value ?? '', false)}`);
    }
    return lines.join('\n') + '\n';
}

/** Header comment for an exported group, the same wording as the Swing tab. */
export function exportHeader(group, all) {
    const what = all ? 'All configuration map entries' : group === null ? 'Ungrouped configuration map entries' : `Configuration map group: ${group}`;
    return `${what}\nExported by the Configuration Map Groups plugin.\nNote: the built-in Import Map replaces the WHOLE configuration map with this file.`;
}
