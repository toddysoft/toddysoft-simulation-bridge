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

/** Value shown next to a tag: from the mappings it is source or target of. */
function valueOf(store, connectionId, address) {
    for (const m of store.mappings.values()) {
        if (m.source.connectionId === connectionId && m.source.address === address) {
            return m.state.sourceValue;
        }
        if (m.target.connectionId === connectionId && m.target.address === address) {
            return m.state.targetValue;
        }
    }
    return undefined;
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

function tagRow(store, connection, tag, onDragStart) {
    const row = el('div', 'tag');
    row.dataset.conn = connection.id;
    row.dataset.address = tag.address;
    const dot = el('span', 'dot' + (mapped(store, connection.id, tag.address) ? ' mapped' : ''));
    dot.title = 'drag to another tag to create a mapping';
    dot.dataset.conn = connection.id;
    dot.dataset.address = tag.address;
    dot.addEventListener('pointerdown', event => onDragStart(event, connection, tag, dot));
    const label = el('span', 'label');
    if (tag.name) {
        label.append(el('span', null, tag.name + ' '));
    }
    label.append(el('span', 'address', tag.address + (tag.valueType ? ' · ' + tag.valueType : '')));
    const value = el('span', 'value', format(valueOf(store, connection.id, tag.address)));
    value.dataset.valueFor = connection.id + '|' + tag.address;
    row.append(label, value, dot);
    return row;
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
        for (const tag of (store.tags.get(c.id) || []).filter(t => matches(t, query))) {
            tags.append(tagRow(store, c, tag, handlers.dragStart));
        }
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

/** Renders the right column (the scene's tags, inputs and outputs). */
export function renderScene(store, container, title, handlers) {
    container.replaceChildren();
    const scene = [...store.connections.values()].find(c => c.role === 'scene');
    if (!scene) {
        title.textContent = 'Factory I/O';
        container.append(el('p', 'hint', 'No scene connection yet: add one with "+ Connection" (role: Factory I/O scene).'));
        return;
    }
    title.textContent = scene.name;
    const head = el('div', 'connection-head');
    head.append(el('span', 'name', scene.connectionString), el('span', 'status ' + scene.state.status, statusText(scene.state)));
    head.addEventListener('click', () => handlers.selectConnection(scene.id));
    container.append(head);
    if (scene.state.error && scene.state.status !== 'CONNECTED') {
        container.append(el('div', 'error-text', scene.state.error));
    }
    const query = store.search.scene;
    const tags = (store.tags.get(scene.id) || []).filter(t => matches(t, query));
    for (const [title, writable] of [['Inputs (sensors)', false], ['Outputs (actuators)', true]]) {
        container.append(el('div', 'group-title', title));
        for (const tag of tags.filter(t => t.writable === writable)) {
            container.append(tagRow(store, scene, tag, handlers.dragStart));
        }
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
