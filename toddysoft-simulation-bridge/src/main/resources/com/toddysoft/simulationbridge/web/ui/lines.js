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

// Mapping lines between the tag lists (SVG) and drag and drop to create mappings.

const SVG = 'http://www.w3.org/2000/svg';

function key(connectionId, address) {
    return connectionId + '|' + address;
}

/** Where a tag's connector is, relative to the SVG; clamped to its list's visible area. */
function anchor(dots, svgRect, connectionId, address, column) {
    const dot = dots.get(key(connectionId, address));
    const list = column.querySelector('.list');
    const listRect = list.getBoundingClientRect();
    const columnRect = column.getBoundingClientRect();
    const edgeX = column.id === 'plc-column' ? columnRect.right - svgRect.left : columnRect.left - svgRect.left;
    let target = dot;
    if (target && target.offsetParent === null) {
        target = folderMarker(target);
    }
    if (!target) {
        return {x: edgeX, y: listRect.top - svgRect.top + 8, hidden: true};
    }
    const r = target.getBoundingClientRect();
    let y = r.top + r.height / 2;
    let hidden = false;
    if (y < listRect.top) {
        y = listRect.top + 4;
        hidden = true;
    } else if (y > listRect.bottom) {
        y = listRect.bottom - 4;
        hidden = true;
    }
    return {x: hidden ? edgeX : r.left + r.width / 2 - svgRect.left, y: y - svgRect.top, hidden};
}

/** The marker of the outermost visible collapsed folder that hides a connector, or null. */
function folderMarker(dot) {
    for (let folder = dot.closest('.folder.collapsed'); folder; folder = folder.parentElement.closest('.folder.collapsed')) {
        const marker = folder.querySelector(':scope > .folder-head > .dot-space');
        if (marker && marker.offsetParent !== null) {
            return marker;
        }
    }
    return null;
}

function curve(a, b, plcToPlc) {
    if (plcToPlc) {
        const bulge = 60 + Math.min(80, Math.abs(b.y - a.y) / 4);
        return `M ${a.x} ${a.y} C ${a.x + bulge} ${a.y}, ${b.x + bulge} ${b.y}, ${b.x} ${b.y}`;
    }
    const dx = (b.x - a.x) / 2;
    return `M ${a.x} ${a.y} C ${a.x + dx} ${a.y}, ${b.x - dx} ${b.y}, ${b.x} ${b.y}`;
}

/** The directions data can flow in, by source and target role. */
const FLOWS = {'plc-scene': 'PLC → scene', 'scene-plc': 'scene → PLC', 'plc-plc': 'PLC → PLC'};

/** Arrowheads per line colour; the tip stops short of the line's end so the target's connector stays visible. */
function arrowheads() {
    const defs = document.createElementNS(SVG, 'defs');
    for (const colour of [...Object.keys(FLOWS), 'failing', 'limited']) {
        const marker = document.createElementNS(SVG, 'marker');
        marker.setAttribute('id', 'arrow-' + colour);
        marker.setAttribute('class', colour);
        marker.setAttribute('viewBox', '0 0 10 10');
        marker.setAttribute('refX', '17');
        marker.setAttribute('refY', '5');
        marker.setAttribute('markerWidth', '13');
        marker.setAttribute('markerHeight', '13');
        marker.setAttribute('markerUnits', 'userSpaceOnUse');
        marker.setAttribute('orient', 'auto');
        const head = document.createElementNS(SVG, 'polygon');
        head.setAttribute('points', '0,0 10,5 0,10 2,5');
        marker.append(head);
        defs.append(marker);
    }
    return defs;
}

/** Draws all mapping lines. */
export function drawLines(store, svg, onSelect) {
    const svgRect = svg.getBoundingClientRect();
    const dots = new Map();
    for (const dot of document.querySelectorAll('.dot')) {
        dots.set(key(dot.dataset.conn, dot.dataset.address), dot);
    }
    const plcColumn = document.getElementById('plc-column');
    const sceneColumn = document.getElementById('scene-column');
    svg.onpointerdown = event => {
        const id = event.target.dataset && event.target.dataset.mapping;
        if (id) {
            event.preventDefault();
            onSelect(id);
        }
    };
    const keep = svg.querySelector('path.drag');
    svg.replaceChildren(arrowheads());
    if (keep) {
        svg.append(keep);
    }
    for (const m of store.mappings.values()) {
        const source = store.connections.get(m.source.connectionId);
        const target = store.connections.get(m.target.connectionId);
        if (!source || !target) {
            continue;
        }
        const a = anchor(dots, svgRect, m.source.connectionId, m.source.address,
            source.role === 'scene' ? sceneColumn : plcColumn);
        const b = anchor(dots, svgRect, m.target.connectionId, m.target.address,
            target.role === 'scene' ? sceneColumn : plcColumn);
        const path = document.createElementNS(SVG, 'path');
        path.setAttribute('d', curve(a, b, source.role === 'plc' && target.role === 'plc'));
        const status = (m.enabled === false ? 'DISABLED' : m.state.status).toLowerCase();
        const flow = source.role + '-' + target.role;
        path.setAttribute('class', `${flow} ${status}` + (store.selected === m.id ? ' selected' : ''));
        // a problem colours the line and its arrowhead; otherwise the colour says which way data flows
        const colour = status === 'failing' || status === 'limited' ? status : status === 'watchdog' ? 'limited' : flow;
        path.setAttribute('marker-end', `url(#arrow-${colour})`);
        const title = document.createElementNS(SVG, 'title');
        title.textContent = `${FLOWS[flow]}: ${m.source.address} → ${m.target.address}: ${m.state.status}`
            + (m.state.cause ? ` (${m.state.cause})` : '');
        path.append(title);
        // A wide invisible stroke makes the line easy to hit; lines are redrawn with every value batch,
        // so selection reacts to pointerdown on the svg rather than to a click on one path element.
        const hit = document.createElementNS(SVG, 'path');
        hit.setAttribute('d', path.getAttribute('d'));
        hit.setAttribute('class', 'hit');
        hit.dataset.mapping = m.id;
        hit.append(title.cloneNode(true));
        svg.append(path, hit);
        if (m.transformation) {
            const mid = {x: (a.x + b.x) / 2, y: (a.y + b.y) / 2};
            const marker = document.createElementNS(SVG, 'circle');
            marker.setAttribute('cx', mid.x + (source.role === 'plc' && target.role === 'plc' ? 45 : 0));
            marker.setAttribute('cy', mid.y);
            marker.setAttribute('r', 5);
            marker.setAttribute('class', 'marker');
            svg.append(marker);
        }
    }
}

/**
 * Starts dragging from a tag's connector. Candidates are highlighted by the local rules (direction,
 * readable/writable); the server checks everything when the mapping is created.
 */
export function startDrag(event, store, svg, start, handlers) {
    event.preventDefault();
    const svgRect = svg.getBoundingClientRect();
    const r = event.target.getBoundingClientRect();
    const origin = {x: r.left + r.width / 2 - svgRect.left, y: r.top + r.height / 2 - svgRect.top};
    const path = document.createElementNS(SVG, 'path');
    path.setAttribute('class', 'drag');
    svg.append(path);
    const rows = [...document.querySelectorAll('.tag')];
    for (const row of rows) {
        const other = {connection: store.connections.get(row.dataset.conn), tag: findTag(store, row.dataset.conn, row.dataset.address)};
        row.classList.add(direction(start, other) ? 'drop-ok' : 'drop-no');
    }
    const move = e => {
        path.setAttribute('d', `M ${origin.x} ${origin.y} L ${e.clientX - svgRect.left} ${e.clientY - svgRect.top}`);
    };
    const up = e => {
        document.removeEventListener('pointermove', move);
        document.removeEventListener('pointerup', up);
        path.remove();
        rows.forEach(row => row.classList.remove('drop-ok', 'drop-no'));
        const row = document.elementFromPoint(e.clientX, e.clientY)?.closest('.tag');
        if (!row) {
            return;
        }
        const other = {connection: store.connections.get(row.dataset.conn), tag: findTag(store, row.dataset.conn, row.dataset.address)};
        const mapping = direction(start, other);
        if (mapping) {
            handlers.create(mapping.source, mapping.target);
        } else if (other.connection && other.connection.id !== start.connection.id) {
            handlers.refused(start, other);
        }
    };
    document.addEventListener('pointermove', move);
    document.addEventListener('pointerup', up);
}

function findTag(store, connectionId, address) {
    return (store.tags.get(connectionId) || []).find(t => t.address === address);
}

/**
 * Source and target of a line between two tags, or null if no mapping can join them: scene inputs are
 * sources, scene outputs targets; between two PLCs the line goes from where the drag started.
 */
export function direction(start, other) {
    if (!other.connection || !other.tag || !start.tag || other.connection.id === start.connection.id) {
        return null;
    }
    const ref = (c, t) => ({connectionId: c.id, address: t.address});
    const a = start;
    const b = other;
    if (a.connection.role === 'scene' && b.connection.role === 'scene') {
        return null;
    }
    if (a.connection.role === 'scene' || b.connection.role === 'scene') {
        const scene = a.connection.role === 'scene' ? a : b;
        const plc = scene === a ? b : a;
        if (scene.tag.writable) {
            return plc.tag.readable ? {source: ref(plc.connection, plc.tag), target: ref(scene.connection, scene.tag)} : null;
        }
        return plc.tag.writable ? {source: ref(scene.connection, scene.tag), target: ref(plc.connection, plc.tag)} : null;
    }
    return a.tag.readable && b.tag.writable ? {source: ref(a.connection, a.tag), target: ref(b.connection, b.tag)} : null;
}
