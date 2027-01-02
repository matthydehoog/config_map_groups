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

/** Like layoutFromProps(propsToObject(raw)), but stored data that can't be read gives an empty layout. */
export function readLayoutLenient(raw) {
    try {
        return layoutFromProps(propsToObject(raw));
    } catch (e) {
        return { groups: [], assignments: {} };
    }
}

/** Groups in order plus assignments (in any order), to tell whether the stored layout changed. */
export function layoutFingerprint(layout) {
    return JSON.stringify([layout.groups, Object.entries(layout.assignments).sort((a, b) => (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0))]);
}

/** The warning to show before saving over changes made elsewhere, or null. Same wording as the Swing tab. */
export function changedElsewhereWarning(map, layout) {
    if (!map && !layout) return null;
    const what = map && layout ? 'The configuration map and its groups were' : map ? 'The configuration map was' : 'The configuration map groups were';
    return `${what} changed on the server since you loaded them, for example in ${map ? 'the Configuration Map tab or ' : ''}this tab by another user. Saving will replace those changes with what is shown here. Save anyway?`;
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

/** Keys that Commons Configuration treats as "load this other file" instead of an entry. */
const INCLUDE_KEYS = ['include', 'includeoptional'];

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
            // A key starting with # or ! would be read back as a comment, and a value's
            // leading space would be skipped as separator whitespace.
            else if (i === 0 && (isKey ? c === '#' || c === '!' : c === ' ')) out += '\\' + c;
            else if (c < ' ' || c > '~') out += hex(c);
            else out += c;
        }
        return out;
    };
    const comment = text => String(text).split(/\r\n|\r|\n/).map(l => '# ' + l).join('\n');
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

/**
 * File name for a group export: configuration-map.cmgroup for all entries,
 * configmap-ungrouped.cmgroup for the ungrouped ones, else configmap-<group>.cmgroup
 * with characters other than letters, digits, . _ and - replaced by _. Same as the Swing tab.
 */
export function exportFileName(group, all) {
    const base = all ? 'configuration-map' : 'configmap-' + (group === null ? 'ungrouped' : group.replace(/[^A-Za-z0-9._-]+/g, '_'));
    return `${base}.${GROUP_FILE_EXTENSION}`;
}

/**
 * Makes file names unique, ignoring case (Windows and macOS folders do), by adding
 * -2, -3, ... before the extension: "a b" and "a_b" would otherwise share a file.
 */
export function uniqueFileNames(names) {
    const taken = new Set();
    return names.map(name => {
        const dot = name.lastIndexOf('.');
        const base = dot > 0 ? name.slice(0, dot) : name;
        const ext = dot > 0 ? name.slice(dot) : '';
        let candidate = name;
        for (let n = 2; taken.has(candidate.toLowerCase()); n++) candidate = `${base}-${n}${ext}`;
        taken.add(candidate.toLowerCase());
        return candidate;
    });
}

/**
 * The export files for Export All Groups: one per group that has entries, in group
 * order, then one for the ungrouped entries if there are any.
 * Returns [{ name, group, count, text }].
 */
export function allGroupFiles(groups, rows) {
    const keyed = rows.filter(r => r.key.trim() !== '');
    const parts = [];
    for (const g of groups) {
        const selected = keyed.filter(r => r.group === g);
        if (selected.length) parts.push({ group: g, selected });
    }
    const ungrouped = keyed.filter(r => !r.group || !groups.includes(r.group));
    if (ungrouped.length) parts.push({ group: null, selected: ungrouped });
    const names = uniqueFileNames(parts.map(p => exportFileName(p.group, false)));
    return parts.map((p, i) => ({ name: names[i], group: p.group, count: p.selected.length, text: rowsToPropertiesFile(p.selected, exportHeader(p.group, false)) }));
}

let crcTable = null;
function crc32(bytes) {
    if (!crcTable) {
        crcTable = new Uint32Array(256);
        for (let n = 0; n < 256; n++) {
            let c = n;
            for (let k = 0; k < 8; k++) c = c & 1 ? 0xEDB88320 ^ (c >>> 1) : c >>> 1;
            crcTable[n] = c >>> 0;
        }
    }
    let crc = 0xFFFFFFFF;
    for (let i = 0; i < bytes.length; i++) crc = crcTable[(crc ^ bytes[i]) & 0xFF] ^ (crc >>> 8);
    return (crc ^ 0xFFFFFFFF) >>> 0;
}

/**
 * A .zip (stored, not compressed) holding the given text files as UTF-8, for browsers
 * that can't write into a folder. Returns a Uint8Array.
 */
export function zipFiles(files, date = new Date()) {
    const enc = new TextEncoder();
    const dosTime = (date.getHours() << 11) | (date.getMinutes() << 5) | (date.getSeconds() >> 1);
    const dosDate = ((Math.max(date.getFullYear(), 1980) - 1980) << 9) | ((date.getMonth() + 1) << 5) | date.getDate();
    const chunks = [];
    const central = [];
    let offset = 0;
    for (const f of files) {
        const name = enc.encode(f.name);
        const data = enc.encode(f.text);
        const crc = crc32(data);
        const local = new DataView(new ArrayBuffer(30));
        local.setUint32(0, 0x04034b50, true);
        local.setUint16(4, 20, true);
        local.setUint16(6, 0x0800, true);      // names are UTF-8
        local.setUint16(8, 0, true);           // stored
        local.setUint16(10, dosTime, true);
        local.setUint16(12, dosDate, true);
        local.setUint32(14, crc, true);
        local.setUint32(18, data.length, true);
        local.setUint32(22, data.length, true);
        local.setUint16(26, name.length, true);
        local.setUint16(28, 0, true);
        const cd = new DataView(new ArrayBuffer(46));
        cd.setUint32(0, 0x02014b50, true);
        cd.setUint16(4, 20, true);
        cd.setUint16(6, 20, true);
        cd.setUint16(8, 0x0800, true);
        cd.setUint16(10, 0, true);
        cd.setUint16(12, dosTime, true);
        cd.setUint16(14, dosDate, true);
        cd.setUint32(16, crc, true);
        cd.setUint32(20, data.length, true);
        cd.setUint32(24, data.length, true);
        cd.setUint16(28, name.length, true);
        cd.setUint32(42, offset, true);
        chunks.push(new Uint8Array(local.buffer), name, data);
        central.push(new Uint8Array(cd.buffer), name);
        offset += 30 + name.length + data.length;
    }
    const cdSize = central.reduce((n, c) => n + c.length, 0);
    const end = new DataView(new ArrayBuffer(22));
    end.setUint32(0, 0x06054b50, true);
    end.setUint16(8, files.length, true);
    end.setUint16(10, files.length, true);
    end.setUint32(12, cdSize, true);
    end.setUint32(16, offset, true);
    const parts = [...chunks, ...central, new Uint8Array(end.buffer)];
    const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
    let pos = 0;
    for (const p of parts) { out.set(p, pos); pos += p.length; }
    return out;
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
 * include and includeoptional lines are never followed (they could pull in other
 * files): they are skipped and counted in skippedIncludes.
 * Returns { header, rows: [{ key, value, comment }], skippedIncludes } in file order.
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
    let skippedIncludes = 0;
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
        pending = [];
        seenEntry = true;
        if (INCLUDE_KEYS.includes(key)) { skippedIncludes++; continue; }
        byKey.delete(key);
        byKey.set(key, { key, value: unescape(line.slice(v)), comment });
    }
    if (!seenEntry) {
        const head = pending.filter(l => l !== null);
        if (head.length) header = head.join('\n');
    }
    return { header, rows: [...byKey.values()], skippedIncludes };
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

/** What an import can do to an entry, in the order the preview lists them. */
const IMPORT_KINDS = ['new', 'changed', 'moved', 'unchanged'];

/**
 * What Import into Group would do to each entry in a file, so it can be shown before
 * it is applied. target is the group to import into, or null for ungrouped. The same
 * rules and wording as the Swing tab (ImportPlan.java).
 * Returns { changes: [{ key, kind, description, current, incoming }], counts, summary, empty };
 * current is null for a new key.
 */
export function importPlan(rows, incoming, target) {
    // Blank and missing are the same, as when the tab checks whether there is something to save.
    const norm = s => (s === null || s === undefined || String(s).trim() === '' ? '' : String(s));
    const byKey = new Map();
    for (const r of rows) if (!byKey.has(r.key)) byKey.set(r.key, r);
    const changes = incoming.map(imp => {
        const current = byKey.get(imp.key) || null;
        const line = (kind, description) => ({ key: imp.key, kind, description, current, incoming: imp });
        if (!current) return line('new', 'New');
        const value = norm(current.value) !== norm(imp.value);
        const comment = norm(current.comment) !== norm(imp.comment);
        const moved = (current.group || null) !== target;
        const from = current.group || UNGROUPED;
        if (value || comment) {
            return line('changed', (value && comment ? 'Value and comment changed' : value ? 'Value changed' : 'Comment changed') + (moved ? `, moves from ${from}` : ''));
        }
        return moved ? line('moved', `Moves from ${from}`) : line('unchanged', 'No change');
    });
    changes.sort((a, b) => IMPORT_KINDS.indexOf(a.kind) - IMPORT_KINDS.indexOf(b.kind));
    const counts = {};
    for (const k of IMPORT_KINDS) counts[k] = changes.filter(c => c.kind === k).length;
    return {
        changes,
        counts,
        summary: IMPORT_KINDS.filter(k => counts[k]).map(k => `${counts[k]} ${k}`).join(', '),
        empty: counts.unchanged === changes.length
    };
}

export const USAGE_OTHER_MAPS = "${key} and $('key') also read other maps, such as the channel map. A variable with the same name there is used first.";
export const USAGE_UNRESOLVED = 'Check these yourself: they get the key from other data, such as a message, so they could read any entry.';
export const USAGE_POSSIBLE = "Possible: the script has only a part of the key, such as site_* for $cfg('site_' + name).";
export const USAGE_SEARCHED = 'Searched: saved channels, code templates, global scripts, alerts and mail settings. Scripts in files outside OIE are not searched.';

const usageLocation = u => {
    let location = u.location || '';
    if (u.line > 0) location += `${location ? ', line ' : 'Line '}${u.line}`;
    if (u.through) location += `, through ${u.through}()`;
    if (u.pattern) location += location ? ` (possible: ${u.pattern})` : `Possible: ${u.pattern}`;
    if (u.enabled === false) location += location ? ' (disabled)' : 'Disabled';
    return location;
};
const usageRow = u => ({ key: u.key, type: u.type, name: u.name, location: usageLocation(u), text: u.text });
const usageWarnings = data => [
    ...(data.hiddenChannels ? ["Your role can't see every channel, so there can be more places."] : []),
    ...(data.notRead && data.notRead.length ? [`These channels could not be searched: ${data.notRead.join(', ')}.`] : [])
];

/**
 * Turns the server's answer to "where are these keys used" into what the Where used dialog
 * shows. The same rules and wording as the Swing tab (UsageReport.java).
 * Returns { summary, warnings, rows, unresolved, possible, otherMaps }; each row is { key, type, name, location, text }.
 */
export function usageReport(keys, raw) {
    const data = (typeof raw === 'string' ? JSON.parse(raw) : raw) || {};
    const found = data.usages || [];
    const usages = keys.flatMap(k => found.filter(u => u.key === k));
    const unused = keys.filter(k => !found.some(u => u.key === k));
    const places = n => (n === 1 ? '1 place' : `${n} places`);
    const possible = usages.filter(u => u.pattern).length;
    const certain = usages.length - possible;
    let summary;
    if (keys.length === 1) {
        if (!usages.length) summary = `"${keys[0]}" was not found anywhere.`;
        else if (!certain) summary = `"${keys[0]}" is possibly used in ${places(possible)}.`;
        else summary = `"${keys[0]}" is used in ${places(certain)}${possible ? `, and possibly in ${possible} more` : ''}.`;
    }
    else if (unused.length === keys.length) summary = `None of the ${keys.length} entries were found.`;
    else summary = `${keys.length - unused.length} of ${keys.length} entries are used, in ${places(usages.length)}${possible ? ` (${possible} possible)` : ''}.`;
    return {
        summary,
        warnings: usageWarnings(data),
        rows: [...usages.map(usageRow), ...(keys.length > 1 ? unused.map(key => ({ key, type: 'Not found', name: '', location: '', text: '' })) : [])],
        unresolved: (data.unresolved || []).map(usageRow),
        possible: possible > 0,
        otherMaps: usages.some(u => u.otherMaps)
    };
}

export const CHECK_MISSING = 'These are looked up in the configuration map, but there is no such entry.';
export const CHECK_MAYBE_MISSING = "${key} and $('key') also read other maps, such as the channel map. These names are not an entry, and nothing was found that puts them in another map.";
export const CHECK_PART = "A key such as site_* is for a lookup like $cfg('site_' + name), when no entry fits it.";
export const CHECK_UNUSED = 'Check before you remove one of these: scripts in files outside OIE, settings of other extensions and other programs can still use it.';

/**
 * Turns the server's check of the whole map into what the Missing and unused dialog shows. The
 * same rules and wording as the Swing tab (CheckReport.java). groups gives the group of every key
 * that was checked. Returns { summary, warnings, missing, maybeMissing, missingKeys,
 * maybeMissingKeys, part, unused, unresolved }; unused has { key, group, found }.
 */
export function checkReport(groups, raw) {
    const data = (typeof raw === 'string' ? JSON.parse(raw) : raw) || {};
    const all = data.missing || [];
    // The key itself already shows that only a part is known.
    const rows = other => all.filter(u => !!u.otherMaps === other).map(u => usageRow({ ...u, pattern: null }));
    const missing = rows(false);
    const maybeMissing = rows(true);
    const count = list => new Set(list.map(r => r.key)).size;
    const found = u => ({ comment: 'Only in a comment', disabled: 'Only in disabled parts', possible: `Only possibly used: ${u.pattern}` }[u.found] || 'Not found');
    const unused = (data.unused || []).map(u => ({ key: u.key, group: groups.get(u.key) || '', found: found(u) }));
    const entries = `Checked ${groups.size} ${groups.size === 1 ? 'entry' : 'entries'}: `;
    return {
        summary: entries + (all.length || unused.length
            ? `${count(missing)} missing, ${count(maybeMissing)} possibly missing and ${unused.length} possibly unused.`
            : 'nothing is missing, and every entry is used.'),
        warnings: usageWarnings(data),
        missing,
        maybeMissing,
        missingKeys: count(missing),
        maybeMissingKeys: count(maybeMissing),
        part: all.some(u => u.pattern),
        unused,
        unresolved: (data.unresolved || []).map(usageRow)
    };
}

export const RENAME_KEPT = 'The value, comment and group stay the same. Click Save afterwards to store the new key.';

/** Why an entry can't get this key, or null if it can. The same rules and wording as the Swing tab (KeyRename.java). */
export function renameProblem(newKey, otherKeys) {
    if (newKey.trim() === '') return 'Enter a key.';
    if (otherKeys.includes(newKey)) return `An entry with the key "${newKey}" already exists.`;
    // The Swing Administrator shows only one of two keys that differ in case, and loses the other on save.
    const other = otherKeys.find(k => k.toLowerCase() === newKey.toLowerCase());
    return other === undefined ? null : `The key "${other}" already exists and differs only in upper and lower case.`;
}

/** Something to know about a key that is allowed, or null. With a name like this, OIE leaves ${name} as it is. */
export function renameHint(newKey) {
    return newKey.trim() === '' || /^[A-Za-z_][A-Za-z0-9_-]*$/.test(newKey) ? null : "${...} can't read a key like this. Only scripts can, with $cfg('...').";
}

/** What the rename means for the places that were found. usedKey is the key they use now. */
export function renameConsequences(usedKey, currentKey, used) {
    return [
        ...(usedKey !== currentKey ? [`On the server this entry is still called "${usedKey}", so these are the places that use that key.`] : []),
        ...(used ? [
            "The places below are not changed. After you save, they don't find the entry until you change the key there too.",
            'Missing / Unused shows which places still use the old key.'
        ] : [])
    ];
}

export const HISTORY_UNKNOWN = "Unknown: the change was not saved through OIE's API, so the server can't tell who made it. The time is when it was noticed.";
export const HISTORY_OFF = 'No history is kept. Choose how long to keep changes to turn it on.';
export const HISTORY_RESTORE = 'Restore puts the old value and comment back in the tab. Click Save afterwards to store them.';
export const HISTORY_CLEAR_WARNING = 'This deletes all changes, with their old values. New changes are still kept. Continue?';
/** The choices for how long changes are kept, in days: -1 is no limit, 0 is off. */
export const HISTORY_DAYS = [30, 90, 365, -1, 0];

export function historyDaysLabel(days) {
    return days === 0 ? "Don't keep history" : days < 0 ? 'No time limit' : days === 365 ? '1 year' : `${days} days`;
}

/** The question before changes are deleted by keeping them shorter, or null if nothing can get lost. */
export function historyShorterWarning(from, to) {
    if (to === 0) return 'This deletes the whole change history, and new changes are no longer kept. Continue?';
    return to > 0 && (from < 0 || to < from) ? `This deletes all changes older than ${historyDaysLabel(to)}. Continue?` : null;
}

/**
 * Turns the server's change history into what the History dialog shows. The same rules and wording
 * as the Swing tab (ChangeHistory.java). formatTime turns milliseconds into text. Returns { days,
 * changes, notes, summary(shown) }; each change is { time, who, key, what, before, after, group },
 * where before and after are { value, comment }, or null when the entry didn't exist.
 */
export function historyReport(raw, formatTime) {
    const data = (typeof raw === 'string' ? JSON.parse(raw) : raw) || {};
    const how = { RESTORE: ' (server restore)', OTHER: ' (script or extension)', OFFLINE: ' (server was off)' };
    const state = s => (s ? { value: s[0], comment: s[1] } : null);
    const what = (before, after) => {
        if (!before) return 'Added';
        if (!after) return 'Removed';
        const value = before.value !== after.value;
        const comment = before.comment !== after.comment;
        return value && comment ? 'Value and comment changed' : value ? 'Value changed' : 'Comment changed';
    };
    const changes = (data.changes || []).map(c => {
        const before = state(c.old);
        const after = state(c.new);
        return { time: formatTime(c.time), who: (c.user ?? 'Unknown') + (how[c.source] || ''), key: c.key, what: what(before, after), before, after, group: c.group ?? null };
    });
    const all = changes.length;
    return {
        days: data.days,
        changes,
        notes: [
            ...((data.changes || []).some(c => (c.user ?? null) === null) ? [HISTORY_UNKNOWN] : []),
            ...(data.trimmed > 0 ? [`There were too many changes to keep all of them, so changes up to ${formatTime(data.trimmed)} can be missing.`] : []),
            ...(data.unreadable > 0 ? [`${data.unreadable === 1 ? '1 change' : `${data.unreadable} changes`} can't be read, because the server's encryption key was replaced.`] : [])
        ],
        summary: shown => (data.days === 0 ? HISTORY_OFF
            : `${all === 0 ? 'No changes' : shown < all ? `Showing ${shown} of ${all} changes` : all === 1 ? '1 change' : `${all} changes`} since ${formatTime(data.since)}.`)
    };
}

/** The changes whose key or user contains the text. */
export function filterHistory(changes, filter) {
    const text = filter.trim().toLowerCase();
    return changes.filter(c => c.key.toLowerCase().includes(text) || c.who.toLowerCase().includes(text));
}

/**
 * What restoring the value from before a change does to the rows of the tab. Returns { problem }
 * when it can't be done, or { row, added }: the restored row, which is new when added is true.
 */
export function restorePlan(rows, groups, change) {
    const row = rows.find(r => r.key === change.key);
    const { value, comment } = change.before;
    if (row) {
        if (row.value === value && row.comment === comment) return { problem: `"${change.key}" already has this value and comment.` };
        return { row: { ...row, value, comment }, added: false };
    }
    const problem = renameProblem(change.key, rows.map(r => r.key));
    if (problem) return { problem: `"${change.key}" can't be restored. ${problem}` };
    return { row: { key: change.key, value, comment, group: groups.includes(change.group) ? change.group : null, propKey: null, prop: null }, added: true };
}
