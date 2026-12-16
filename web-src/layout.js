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

/** File extension of group export files. */
export const GROUP_FILE_EXTENSION = 'cmgroup';

/**
 * Group export files carry this as an include line. Commons Configuration, which the
 * built-in Import Map uses (and the web admin's copy of it), can't resolve it and
 * refuses the file, so a group file can't replace the whole configuration map by
 * accident. Import into Group skips the line. Same text as GroupExport.MARKER.
 */
export const GROUP_FILE_MARKER = 'Configuration Map Groups export. Import it with Import into Group in the Config Map Groups tab. Import Map would replace the whole configuration map.';

const isMarkerLine = line => {
    const m = /^\s*include\s*[=:]\s*(.*)$/.exec(line);
    return !!m && m[1].trim() === GROUP_FILE_MARKER;
};

/** True if the text is a group export file (it has the marker include line). */
export function isGroupFile(text) {
    return String(text).split(/\r\n|\r|\n/).some(isMarkerLine);
}

/**
 * A group export file (.cmgroup) with the given rows: the header as # lines, the
 * marker include line, then the entries sorted by key with their comments as # lines
 * above them. Keys and values are escaped like Apache Commons Configuration writes
 * them (non-ASCII as \uXXXX); comments are written as they are. Byte for byte the
 * same as the Swing tab's export (GroupExport.write).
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
    lines.push(`include = ${GROUP_FILE_MARKER}`, '');
    for (const r of sorted) {
        if (r.comment && r.comment.trim() !== '') lines.push(comment(r.comment));
        lines.push(`${esc(r.key, true)} = ${esc(r.value ?? '', false)}`);
    }
    return lines.join('\n') + '\n';
}

/** Header comment for an exported group, the same wording as the Swing tab. */
export function exportHeader(group, all) {
    const what = all ? 'All configuration map entries' : group === null ? 'Ungrouped configuration map entries' : `Configuration map group: ${group}`;
    return `${what}\nExported by the Configuration Map Groups plugin.\nImport this file with Import into Group in the Config Map Groups tab. The built-in Import Map refuses it.`;
}

/**
 * Reads a .properties file the way Apache Commons Configuration does for the
 * built-in Import Map: # and ! comment lines, line continuations, =, : or
 * whitespace separators and \uXXXX / \n style escapes. The comment lines right
 * above an entry become its comment (with the comment character and the spaces
 * after it removed). Comment lines at the start of the file that are followed by
 * a blank line are the header. A key that occurs twice keeps its last value.
 * Returns { header, rows: [{ key, value, comment }] } in file order.
 */
export function parsePropertiesFile(text) {
    const physical = String(text).replace(/^﻿/, '').split(/\r\n|\r|\n/);
    const isComment = l => /^\s*[#!]/.test(l);
    const stripComment = l => l.replace(/^\s*[#!]\s*/, '');
    const endsWithContinuation = l => {
        let n = 0;
        for (let i = l.length - 1; i >= 0 && l[i] === '\\'; i--) n++;
        return n % 2 === 1;
    };
    const unescape = s => {
        let out = '';
        for (let i = 0; i < s.length; i++) {
            const c = s[i];
            if (c !== '\\' || i === s.length - 1) { out += c; continue; }
            const n = s[++i];
            if (n === 't') out += '\t';
            else if (n === 'n') out += '\n';
            else if (n === 'r') out += '\r';
            else if (n === 'f') out += '\f';
            else if (n === 'u' && /^[0-9A-Fa-f]{4}$/.test(s.substr(i + 1, 4))) { out += String.fromCharCode(parseInt(s.substr(i + 1, 4), 16)); i += 4; }
            else out += n;
        }
        return out;
    };

    let header = null;
    let pending = [];        // comment lines (and '' for blank lines) since the last entry
    let seenEntry = false;
    const byKey = new Map();
    for (let i = 0; i < physical.length; i++) {
        let line = physical[i];
        if (line.trim() === '') { pending.push(null); continue; }
        if (isComment(line)) { pending.push(stripComment(line)); continue; }
        if (isMarkerLine(line)) { pending.push(null); continue; }
        line = line.replace(/^\s+/, '');
        while (endsWithContinuation(line) && i + 1 < physical.length) {
            line = line.slice(0, -1) + physical[++i].replace(/^\s+/, '');
        }
        // Key: up to the first unescaped =, : or whitespace.
        let k = 0;
        while (k < line.length && !/[=:\s]/.test(line[k])) k += line[k] === '\\' ? 2 : 1;
        const rawKey = line.slice(0, k);
        let v = k;
        while (v < line.length && /[ \t\f]/.test(line[v])) v++;
        if (v < line.length && (line[v] === '=' || line[v] === ':')) v++;
        while (v < line.length && /[ \t\f]/.test(line[v])) v++;

        if (!seenEntry) {
            const lastBlank = pending.lastIndexOf(null);
            if (lastBlank >= 0) {
                const head = pending.slice(0, lastBlank).filter(l => l !== null);
                if (head.length) header = head.join('\n');
                pending = pending.slice(lastBlank + 1);
            }
        }
        const comment = pending.filter(l => l !== null).join('\n');
        const key = unescape(rawKey);
        byKey.delete(key);
        byKey.set(key, { key, value: unescape(line.slice(v)), comment });
        pending = [];
        seenEntry = true;
    }
    if (!seenEntry) {
        const head = pending.filter(l => l !== null);
        if (head.length) header = head.join('\n');
    }
    return { header, rows: [...byKey.values()] };
}

/** The group named in an exported file's header ("Configuration map group: X"), or null. */
export function groupFromHeader(header) {
    if (!header) return null;
    for (const line of String(header).split(/\r?\n/)) {
        const m = /^\s*Configuration map group:\s*(.*?)\s*$/.exec(line);
        if (m && isValidGroupName(m[1])) return m[1];
    }
    return null;
}
