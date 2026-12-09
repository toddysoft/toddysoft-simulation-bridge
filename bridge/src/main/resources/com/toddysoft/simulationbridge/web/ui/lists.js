/*
 * Copyright 2026 Christofer Dutz
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// The two tag lists: PLC connections with their tags (left) and the scene's tags (right).

/** Formats a value for display. */
export function format(value) {
    if (value === null || value === undefined) {
        return '';
    }
    if (typeof value === 'number') {
        return Number.isInteger(value) ? String(value) : value.toPrecision(6).replace(/\.?0+$/, '');
    }
    return String(value);
}

function el(tag, className, text) {
    const node = document.createElement(tag);
    if (className) {
        node.className = className;
    }
    if (text !== undefined && text !== null) {
        node.textContent = text;
    }
    return node;
}

function matches(tag, query) {
    if (!query) {
        return true;
    }
    const q = query.toLowerCase();
    return tag.address.toLowerCase().includes(q) || (tag.name || '').toLowerCase().includes(q);
}

/** Value shown next to a tag: from the mappings it is source or target of, else as read for display. */
function valueOf(store, connectionId, address) {
    for (const m of store.mappings.values()) {
        if (m.source.connectionId === connectionId && m.source.address === address) {
            return m.state.sourceValue;
        }
        if (m.target.connectionId === connectionId && m.target.address === address) {
            return m.state.targetValue;
        }
    }
    return store.tagValues?.get(connectionId)?.get(address);
}

function mapped(store, connectionId, address) {
    for (const m of store.mappings.values()) {
        if ((m.source.connectionId === connectionId && m.source.address === address)
            || (m.target.connectionId === connectionId && m.target.address === address)) {
            return true;
        }
    }
    return false;
}

/** Value types that are no single value: a tag of such a type, or an array, gets no connector. */
const COMPOUND = new Set(['Struct', 'List']);

function mappable(tag) {
    return !tag.array && !COMPOUND.has(tag.valueType);
}

const INDENT = 14;

/** What a re-import found about a tag, for its chip. */
const MARKERS = {
    new: 'new', removed: 'removed', renamed: 'renamed', addressChanged: 'moved', typeChanged: 'type changed',
};

function markerChip(tag) {
    const chip = el('span', 'chip marker ' + tag.marker, MARKERS[tag.marker] || tag.marker);
    const p = tag.previous;
    if (p) {
        chip.title = `before: ${p.name} ${p.address} · ${p.type}`;
    } else if (tag.marker === 'removed') {
        chip.title = 'no longer in the I/O list; its mappings carry no values until it comes back or is deleted';
    }
    return chip;
}

function tagRow(store, connection, tag, label, depth, onDragStart) {
    const row = el('div', 'row' + (mappable(tag) ? ' tag' : '') + (tag.marker === 'removed' ? ' removed' : ''));
    row.style.paddingLeft = (10 + depth * INDENT) + 'px';
    row.dataset.conn = connection.id;
    row.dataset.address = tag.address;
    const text = el('span', 'label');
    if (label) {
        text.append(el('span', null, label + ' '));
    }
    text.append(el('span', 'address', tag.address + (tag.valueType ? ' · ' + tag.valueType : '')));
    if (tag.marker) {
        text.append(markerChip(tag));
    }
    if (tag.device && tag.device !== label) {
        row.title = tag.device + (tag.line ? ` (I/O list line ${tag.line})` : '');
    }
    if (!mappable(tag)) {
        row.title = (tag.array ? 'an array' : 'a ' + tag.valueType) + ' cannot be mapped as a whole';
        row.append(text, el('span', 'value'), el('span', 'dot-space'));
        return row;
    }
    const dot = el('span', 'dot' + (mapped(store, connection.id, tag.address) ? ' mapped' : ''));
    dot.title = 'drag to another tag to create a mapping';
    dot.dataset.conn = connection.id;
    dot.dataset.address = tag.address;
    dot.addEventListener('pointerdown', event => onDragStart(event, connection, tag, dot));
    const value = el('span', 'value', format(valueOf(store, connection.id, tag.address)));
    value.dataset.valueFor = connection.id + '|' + tag.address;
    row.append(text, value, dot);
    return row;
}

/**
 * Builds the tag tree from the tags' browse paths. A node is a folder if it has children; a folder may
 * have a tag of its own (a structure). Tags without a path (added by address) are top-level leaves.
 */
function tree(tags) {
    const root = {children: new Map()};
    for (const tag of tags) {
        const path = tag.path && tag.path.length > 0 ? tag.path : null;
        if (!path) {
            root.children.set('\u0000' + tag.address, {name: tag.name, tag, children: new Map(), path: []});
            continue;
        }
        let node = root;
        for (let i = 0; i < path.length; i++) {
            let child = node.children.get(path[i]);
            if (!child) {
                child = {name: path[i], children: new Map(), path: path.slice(0, i + 1)};
                node.children.set(path[i], child);
            }
            node = child;
        }
        if (!node.tag) {
            node.tag = tag;
        } else {
            // a second tag with the same path: listed next to the first
            const parent = path.length === 1 ? root : find(root, path.slice(0, -1));
            parent.children.set(path[path.length - 1] + '\u0000' + tag.address,
                {name: path[path.length - 1], tag, children: new Map(), path});
        }
    }
    return root;
}

function find(root, path) {
    let node = root;
    for (const name of path) {
        node = node.children.get(name);
    }
    return node;
}

function countTags(node) {
    let n = 0;
    for (const child of node.children.values()) {
        n += (child.tag ? 1 : 0) + countTags(child);
    }
    return n;
}

function containsMapped(store, connection, node) {
    for (const child of node.children.values()) {
        if ((child.tag && mapped(store, connection.id, child.tag.address)) || containsMapped(store, connection, child)) {
            return true;
        }
    }
    return false;
}

/** Appends a tree's nodes; folders are collapsed unless opened (or a search is active). */
function renderTree(store, connection, node, depth, container, handlers, searching) {
    for (const child of node.children.values()) {
        if (child.children.size === 0) {
            container.append(tagRow(store, connection, child.tag, child.name, depth, handlers.dragStart));
            continue;
        }
        const key = connection.id + '|' + child.path.join('\u0001');
        const open = searching || store.open.has(key);
        const folder = el('div', 'folder' + (open ? '' : ' collapsed'));
        const head = el('div', 'row folder-head');
        head.style.paddingLeft = (10 + depth * INDENT) + 'px';
        const text = el('span', 'label');
        text.append(el('span', 'caret', open ? '▾' : '▸'), el('span', null, child.name + ' '));
        const details = (child.tag ? child.tag.address + (child.tag.valueType ? ' · ' + child.tag.valueType : '') + ' · ' : '')
            + countTags(child) + (countTags(child) === 1 ? ' tag' : ' tags');
        text.append(el('span', 'address', details));
        const marker = el('span', 'dot-space' + (!open && containsMapped(store, connection, child) ? ' mapped-inside' : ''));
        head.append(text, el('span', 'value'), marker);
        head.addEventListener('click', () => handlers.toggleFolder(key));
        const children = el('div', 'folder-children');
        if (open) {
            renderTree(store, connection, child, depth + 1, children, handlers, searching);
        } else {
            // collapsed: only the connectors, so that mapping lines can end at the folder
            for (const tag of hiddenMapped(store, connection, child)) {
                const dot = el('span', 'dot');
                dot.dataset.conn = connection.id;
                dot.dataset.address = tag.address;
                children.append(dot);
            }
        }
        folder.append(head, children);
        container.append(folder);
    }
}

function hiddenMapped(store, connection, node) {
    const found = [];
    for (const child of node.children.values()) {
        if (child.tag && mapped(store, connection.id, child.tag.address)) {
            found.push(child.tag);
        }
        found.push(...hiddenMapped(store, connection, child));
    }
    return found;
}

/** Renders the left column (PLC connections). */
export function renderPlcs(store, container, handlers) {
    container.replaceChildren();
    const query = store.search.plc;
    const plcs = [...store.connections.values()].filter(c => c.role === 'plc');
    if (plcs.length === 0) {
        container.append(el('p', 'hint', 'No PLC connection yet: add one with "+ Connection".'));
    }
    for (const c of plcs) {
        const box = el('div', 'connection' + (store.collapsed.has(c.id) ? ' collapsed' : ''));
        box.dataset.conn = c.id;
        const head = el('div', 'connection-head');
        const caret = el('span', null, store.collapsed.has(c.id) ? '▸' : '▾');
        const status = el('span', 'status ' + c.state.status, statusText(c.state));
        head.append(caret, el('span', 'name', c.name), status);
        head.addEventListener('click', () => handlers.selectConnection(c.id));
        caret.addEventListener('click', event => {
            event.stopPropagation();
            handlers.toggle(c.id);
        });
        box.append(head);
        if (c.state.error && c.state.status !== 'CONNECTED') {
            box.append(el('div', 'error-text', c.state.error));
        }
        const tags = el('div', 'tags');
        const matching = (store.tags.get(c.id) || []).filter(t => matches(t, query));
        renderTree(store, c, tree(matching), 0, tags, handlers, !!query);
        const add = el('form', 'add-tag');
        const input = el('input');
        input.placeholder = 'add tag by address, e.g. %DB1.DBD0:REAL';
        const button = el('button', null, 'Add');
        button.type = 'submit';
        add.append(input, button);
        add.addEventListener('submit', event => {
            event.preventDefault();
            handlers.addTag(c.id, input.value.trim());
        });
        tags.append(add);
        box.append(tags);
        container.append(box);
    }
}

const ms = value => (value === null || value === undefined) ? '–' : `${Number(value).toFixed(1)} ms`;

/** OIP's panel above the tags: the imported I/O list, how the scene is polled, the PLCs' health. */
function oipPanel(store, scene, container, handlers) {
    const panel = el('div', 'scene-panel');
    const list = store.ioList;
    const block = el('div', 'io-list');
    const what = el('div', 'io-list-head');
    what.append(el('span', 'name', list ? list.path : 'No I/O list imported yet'));
    if (list) {
        what.append(el('span', 'hint', ` · ${list.tags} tags · ${new Date(list.importedAt).toLocaleString()}`));
    }
    const importButton = el('button', null, 'Import I/O list…');
    importButton.type = 'button';
    importButton.addEventListener('click', () => handlers.importIoList());
    const actions = el('div', 'io-list-actions');
    actions.append(importButton);
    if (list && list.reimportable) {
        const again = el('button', null, 'Re-import');
        again.type = 'button';
        again.addEventListener('click', () => handlers.reimportIoList());
        actions.append(again);
    }
    block.append(what, actions);
    if (list && list.changedOnDisk) {
        const banner = el('div', 'banner info', 'The I/O list changed on disk. ');
        const again = el('button', null, 'Re-import');
        again.type = 'button';
        again.addEventListener('click', () => handlers.reimportIoList());
        banner.append(again);
        block.append(banner);
    }
    const markers = list ? list.markers || {} : {};
    const changes = Object.entries(markers).filter(([marker]) => marker !== 'removed');
    if (changes.length || markers.removed) {
        const summary = el('div', 'io-list-changes');
        summary.append(el('span', null, Object.entries(markers)
            .map(([marker, n]) => `${n} ${MARKERS[marker] || marker}`).join(', ') + ' '));
        if (changes.length) {
            const seen = el('button', null, 'Mark all as seen');
            seen.type = 'button';
            seen.addEventListener('click', () => handlers.acknowledgeIoList());
            summary.append(seen);
        }
        block.append(summary);
    }
    if (list && list.rejected && list.rejected.length) {
        const details = el('details', 'rejected');
        details.append(el('summary', null, `${list.rejected.length} row(s) not imported`));
        for (const row of list.rejected) {
            const item = el('div', 'rejected-row');
            item.append(el('span', 'address', `line ${row.line}: `), el('span', null, row.reason));
            item.title = row.text;
            details.append(item);
        }
        block.append(details);
    }
    panel.append(block);

    const stats = store.scene.stats;
    if (stats) {
        panel.append(el('div', 'hint', `polled every ${ms(stats.pollIntervalMs)} (set: ${stats.configuredPollMs} ms)`
            + ` · values change every ${ms(stats.refreshIntervalMs)}`));
    }
    panel.append(healthChips(store));
    container.append(panel);
}

/** One chip per PLC: answering, or stale since when (and how many actuators the watchdog holds). */
export function healthChips(store) {
    const chips = el('div', 'health');
    for (const c of store.connections.values()) {
        if (c.role !== 'plc') {
            continue;
        }
        const h = store.health.get(c.id);
        const healthy = !h || h.healthy;
        const chip = el('span', 'chip ' + (healthy ? 'ok' : 'stale'), c.name + (healthy ? ' ✓'
            : ` stale${h.holding ? `, watchdog holds ${h.holding}` : ''}`));
        if (!healthy) {
            chip.title = `${h.cause} (since ${new Date(h.since).toLocaleTimeString()})`;
        }
        chips.append(chip);
    }
    return chips;
}

/** Renders the right column (the scene's tags, inputs and outputs). */
export function renderScene(store, container, title, handlers) {
    container.replaceChildren();
    const oip = store.simulator === 'oip';
    const scene = [...store.connections.values()].find(c => c.role === 'scene');
    if (!scene) {
        title.textContent = oip ? 'Open Industry Project' : 'Factory I/O';
        container.append(el('p', 'hint', `No scene connection yet: add one with "+ Connection" (role: ${oip
            ? 'Open Industry Project' : 'Factory I/O'} scene).`));
        if (oip) {
            oipPanel(store, null, container, handlers);
        }
        return;
    }
    title.textContent = scene.name;
    const head = el('div', 'connection-head');
    head.append(el('span', 'name', scene.connectionString), el('span', 'status ' + scene.state.status, statusText(scene.state)));
    head.addEventListener('click', () => handlers.selectConnection(scene.id));
    container.append(head);
    if (scene.state.error && scene.state.status !== 'CONNECTED') {
        container.append(el('div', 'error-text', scene.state.error));
        if (store.scene.connectionHint) {
            container.append(el('div', 'hint', store.scene.connectionHint));
        }
    }
    if (oip) {
        oipPanel(store, scene, container, handlers);
    }
    const query = store.search.scene;
    const tags = (store.tags.get(scene.id) || []).filter(t => matches(t, query));
    // imported tags say their direction (a removed one is neither readable nor writable)
    const actuator = t => t.direction ? t.direction === 'actuator' : t.writable;
    for (const [title, outputs] of [['Inputs (sensors)', false], ['Outputs (actuators)', true]]) {
        container.append(el('div', 'group-title', title));
        renderTree(store, scene, tree(tags.filter(t => actuator(t) === outputs)), 0, container, handlers, !!query);
    }
    for (const row of container.querySelectorAll('.row.removed')) {
        row.title = 'removed from the I/O list: click to delete it (with its mappings)';
        row.addEventListener('click', event => {
            if (!event.target.classList.contains('dot')) {
                handlers.removeTag(row.dataset.address);
            }
        });
    }
}

export function statusText(state) {
    switch (state.status) {
        case 'CONNECTED': return '● connected';
        case 'CONNECTING': return '○ connecting';
        case 'FAILING': return '● failing' + (state.nextAttempt ? ', retry ' + relative(state.nextAttempt) : '');
        case 'DRIVER_MISSING': return '● driver missing';
        default: return state.status.toLowerCase();
    }
}

function relative(iso) {
    const seconds = Math.max(0, Math.round((Date.parse(iso) - Date.now()) / 1000));
    return seconds <= 1 ? 'now' : `in ${seconds} s`;
}

/** Updates the value texts in place (for value events, without re-rendering). */
export function updateValues(store) {
    for (const node of document.querySelectorAll('[data-value-for]')) {
        const [connectionId, ...rest] = node.dataset.valueFor.split('|');
        node.textContent = format(valueOf(store, connectionId, rest.join('|')));
    }
}
