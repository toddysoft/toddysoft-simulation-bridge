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

// The bridge's UI: state from /api/state and /api/events, lists, lines, details.

import {api, events, ApiFailure} from './api.js';
import {renderPlcs, renderScene, updateValues, format, statusText} from './lists.js';
import {drawLines, startDrag} from './lines.js';
import {toast, confirm, connectionDialog, importDialog} from './dialogs.js';

const store = {
    bridge: {paused: false},
    connections: new Map(),
    tags: new Map(),
    tagValues: new Map(),    // connection id → Map(address → value), for tags read for display (the scene's)
    mappings: new Map(),
    selected: null,          // mapping id
    selectedConnection: null,
    collapsed: new Set(),
    open: new Set(),         // opened tag folders: connection id | path
    search: {plc: '', scene: ''},
    simulator: 'factory-io',
    scene: {actions: [], limits: [], stats: null},
    measurement: null,
    ioList: null,
    watchdog: {enabled: false, timeoutMs: 1000},
    health: new Map(),       // PLC connection id → health
};

const $ = id => document.getElementById(id);

// ------------------------------------------------------------------------------------------------
// Loading and live updates
// ------------------------------------------------------------------------------------------------

function applySnapshot(snapshot) {
    store.bridge = snapshot.bridge || {};
    store.simulator = snapshot.simulator || 'factory-io';
    store.scene = snapshot.scene || {actions: [], limits: [], stats: null};
    store.measurement = snapshot.measurement || null;
    store.ioList = snapshot.ioList || null;
    store.watchdog = snapshot.watchdog || {enabled: false, timeoutMs: 1000};
    store.health = new Map((snapshot.health || []).map(h => [h.connectionId, h]));
    store.connections = new Map(snapshot.connections.map(c => [c.id, c]));
    store.mappings = new Map(snapshot.mappings.map(m => [m.id, m]));
    store.tagValues = new Map(Object.entries(snapshot.tagValues || {})
        .map(([id, values]) => [id, new Map(Object.entries(values))]));
    for (const id of [...store.tags.keys()]) {
        if (!store.connections.has(id)) {
            store.tags.delete(id);
        }
    }
}

async function loadTags(connectionId) {
    try {
        const page = await api('GET', `/api/connections/${connectionId}/tags?limit=100000`);
        store.tags.set(connectionId, page.tags);
    } catch (e) {
        store.tags.set(connectionId, []);
    }
}

async function reload() {
    applySnapshot(await api('GET', '/api/state'));
    await Promise.all([...store.connections.keys()].map(loadTags));
    render();
}

let pending = null;
function scheduleRender(full) {
    if (full) {
        pending = 'full';
    } else if (!pending) {
        pending = 'values';
    }
    requestAnimationFrame(() => {
        const what = pending;
        pending = null;
        if (what === 'full') {
            render();
        } else if (what === 'values') {
            updateValues(store);
            redrawLines();
            renderDetails();
        }
    });
}

function onEvent(type, data) {
    switch (type) {
        case 'snapshot':
            reload();
            break;
        case 'config':
            reload();
            break;
        case 'connection': {
            const c = store.connections.get(data.connectionId);
            if (c) {
                c.state = data;
                scheduleRender(true);
            }
            break;
        }
        case 'tags':
            store.tags.set(data.connectionId, data.tags);
            scheduleRender(true);
            break;
        case 'values':
            for (const state of data) {
                const m = store.mappings.get(state.mappingId);
                if (m && !state.removed) {
                    m.state = state;
                }
            }
            scheduleRender(false);
            break;
        case 'tagValues':
            for (const {connectionId, address, value} of data) {
                if (!store.tagValues.has(connectionId)) {
                    store.tagValues.set(connectionId, new Map());
                }
                if (value === null || value === undefined) {
                    store.tagValues.get(connectionId).delete(address);
                } else {
                    store.tagValues.get(connectionId).set(address, value);
                }
            }
            scheduleRender(false);
            break;
        case 'bridge':
            store.bridge = data;
            renderHeader();
            break;
        case 'scene':
            store.scene.stats = data;
            renderHeader();
            break;
        case 'measurement':
            store.measurement = data;
            renderMeasurement();
            break;
        case 'ioList':
            store.ioList = data;
            scheduleRender(true);
            break;
        case 'health':
            if (data && data.connectionId) {
                store.health.set(data.connectionId, data);
            }
            scheduleRender(true);
            break;
        case 'disconnected':
            $('bridge-state').textContent = 'reconnecting…';
            $('bridge-state').className = 'badge failing';
            break;
    }
}

// ------------------------------------------------------------------------------------------------
// Rendering
// ------------------------------------------------------------------------------------------------

const handlers = {
    dragStart: (event, connection, tag) => startDrag(event, store, $('lines'), {connection, tag}, {
        create: createMapping,
        refused: (a, b) => toast(`No mapping possible between ${a.tag.address} and ${b.tag ? b.tag.address : '?'}`
            + ' (scene inputs are sources, scene outputs targets; the source must be readable, the target writable)', true),
    }),
    selectConnection: id => {
        store.selectedConnection = id;
        store.selected = null;
        render();
    },
    toggle: id => {
        if (store.collapsed.has(id)) {
            store.collapsed.delete(id);
        } else {
            store.collapsed.add(id);
        }
        render();
    },
    toggleFolder: key => {
        if (store.open.has(key)) {
            store.open.delete(key);
        } else {
            store.open.add(key);
        }
        render();
    },
    addTag: async (connectionId, address) => {
        if (!address) {
            return;
        }
        try {
            await api('POST', `/api/connections/${connectionId}/tags`, {address});
            toast(`Tag ${address} added`);
        } catch (e) {
            toast(e.message, true);
        }
    },
};

function renderHeader() {
    const paused = !!store.bridge.paused;
    $('bridge-state').textContent = paused ? 'paused' : 'running';
    $('bridge-state').className = 'badge' + (paused ? ' paused' : '');
    $('pause').textContent = paused ? 'Resume' : 'Pause';
    $('simulator').value = store.simulator;
    $('watchdog').textContent = 'Watchdog: ' + (store.watchdog.enabled ? 'on' : 'off');
    if (store.simulator === 'oip') {
        const stats = store.scene.stats;
        $('scene-state').textContent = stats && stats.pollIntervalMs !== null
            ? `OIP: polling every ${ms(stats.pollIntervalMs)}, values change every ${ms(stats.refreshIntervalMs)}`
            : 'OIP: not polled';
        $('scene-state').className = 'badge' + (stats && stats.pollIntervalMs !== null ? '' : ' muted');
    } else {
        const running = store.bridge.sceneRunning;
        $('scene-state').textContent = running === true ? 'scene: running' : running === false ? 'scene: stopped' : 'scene: unknown';
        $('scene-state').className = 'badge' + (running === true ? '' : ' muted');
    }
    const error = store.bridge.configError;
    $('config-error').hidden = !error;
    $('config-error').textContent = error ? 'Configuration not loaded, bridging stopped: ' + error : '';
}

// ------------------------------------------------------------------------------------------------
// Latency measurement
// ------------------------------------------------------------------------------------------------

const ms = value => (value === null || value === undefined) ? '–' : `${Number(value).toFixed(2)} ms`;

/** Mappings from a scene tag to a PLC (sensor) or from a PLC to a scene tag (actuator). */
function roundTripMappings(fromScene) {
    const isScene = ref => store.connections.get(ref.connectionId)?.role === 'scene';
    return [...store.mappings.values()].filter(m => isScene(m.source) === fromScene && isScene(m.target) !== fromScene);
}

function fillSelect(select, mappings) {
    const before = select.value;
    select.replaceChildren(...mappings.map(m => {
        const option = document.createElement('option');
        option.value = m.id;
        option.textContent = `${nameOf(m.source)} → ${nameOf(m.target)}`;
        return option;
    }));
    if (mappings.some(m => m.id === before)) {
        select.value = before;
    }
}

function renderMeasurement() {
    const dialog = $('measure-dialog');
    if (!dialog.open) {
        return;
    }
    const m = store.measurement || {running: false, samples: 0, legs: []};
    const form = $('measure-form');
    form.sensor.disabled = m.running;
    form.actuator.disabled = m.running;
    $('measure-toggle').textContent = m.running ? 'Stop' : 'Start';
    $('measure-table').tBodies[0].replaceChildren(...(m.legs || []).map(leg => {
        const row = document.createElement('tr');
        for (const text of [leg.name, ms(leg.medianMs), ms(leg.p95Ms), ms(leg.worstMs)]) {
            const cell = document.createElement('td');
            cell.textContent = text;
            row.append(cell);
        }
        return row;
    }));
    const stats = store.scene.stats;
    $('measure-info').textContent = `${m.samples || 0} round trip(s)`
        + (stats ? ` · scene polled every ${ms(stats.pollIntervalMs)}, values change every ${ms(stats.refreshIntervalMs)}` : '');
}

function wireMeasurement() {
    const form = $('measure-form');
    $('measure').addEventListener('click', () => {
        fillSelect(form.sensor, roundTripMappings(true));
        fillSelect(form.actuator, roundTripMappings(false));
        $('measure-error').textContent = '';
        $('measure-dialog').showModal();
        renderMeasurement();
    });
    $('measure-close').addEventListener('click', () => $('measure-dialog').close());
    $('measure-toggle').addEventListener('click', async () => {
        $('measure-error').textContent = '';
        try {
            store.measurement = store.measurement?.running
                ? await api('DELETE', '/api/measurement')
                : await api('POST', '/api/measurement', {sensorMappingId: form.sensor.value, actuatorMappingId: form.actuator.value});
            renderMeasurement();
        } catch (e) {
            $('measure-error').textContent = e.message;
        }
    });
}

// ------------------------------------------------------------------------------------------------
// Simulator and OIP's I/O list
// ------------------------------------------------------------------------------------------------

const SIMULATORS = {'factory-io': 'Factory I/O', 'oip': 'Open Industry Project'};

async function switchSimulator(target) {
    const name = SIMULATORS[target];
    try {
        try {
            await api('PUT', '/api/simulator', {simulator: target});
        } catch (e) {
            if (!(e instanceof ApiFailure && e.status === 409 && e.body.details)) {
                throw e;
            }
            const list = document.createElement('ul');
            for (const m of e.body.details.mappings) {
                const li = document.createElement('li');
                li.textContent = `${nameOf(m.source)} → ${nameOf(m.target)}`;
                list.append(li);
            }
            const body = document.createElement('div');
            body.append(document.createTextNode(`Bridging stops. These ${e.body.details.mappings.length} mapping(s) to `
                + 'the scene will be removed; PLC connections and PLC-to-PLC mappings stay:'), list);
            if (!await confirm(`Switch to ${name}?`, body)) {
                $('simulator').value = store.simulator;
                return;
            }
            await api('PUT', '/api/simulator', {simulator: target, discardSceneMappings: true});
        }
        toast(`Switched to ${name}; bridging is paused until you resume it`);
    } catch (e) {
        $('simulator').value = store.simulator;
        toast(e.message, true);
    }
}

function importResult(answer) {
    if (!answer) {
        return;
    }
    const markers = Object.entries(answer.markers || {}).map(([m, n]) => `${n} ${m}`).join(', ');
    toast(`${answer.tags} tag(s) imported` + (answer.rejected.length ? `, ${answer.rejected.length} row(s) not imported` : '')
        + (answer.flagged.length ? `, ${answer.flagged.length} flagged` : '') + (markers ? ` (${markers})` : ''));
}

Object.assign(handlers, {
    importIoList: async () => importResult(await importDialog()),
    reimportIoList: async () => {
        try {
            importResult(await api('POST', '/api/io-list/reimport'));
        } catch (e) {
            toast(e.message, true);
        }
    },
    removeTag: async address => {
        const path = `/api/io-list/tags/${encodeURIComponent(address)}`;
        try {
            await api('DELETE', path);
        } catch (e) {
            if (e instanceof ApiFailure && e.status === 409 && e.body.details) {
                const list = document.createElement('ul');
                for (const m of e.body.details.mappings) {
                    const li = document.createElement('li');
                    li.textContent = `${nameOf(m.source)} → ${nameOf(m.target)}`;
                    list.append(li);
                }
                const body = document.createElement('div');
                body.append(document.createTextNode(`${address} is no longer in the I/O list. Deleting it also deletes:`), list);
                if (await confirm(`Delete ${address}?`, body)) {
                    await api('DELETE', path + '?confirm=true').catch(err => toast(err.message, true));
                }
                return;
            }
            toast(e.message, true);
        }
    },
    acknowledgeIoList: async () => {
        try {
            await api('POST', '/api/io-list/acknowledge');
        } catch (e) {
            toast(e.message, true);
        }
    },
});

function render() {
    renderHeader();
    renderPlcs(store, $('plc-list'), handlers);
    renderScene(store, $('scene-list'), $('scene-title'), handlers);
    redrawLines();
    renderDetails();
}

function redrawLines() {
    drawLines(store, $('lines'), id => {
        store.selected = id;
        store.selectedConnection = null;
        redrawLines();
        renderDetails();
    });
}

// ------------------------------------------------------------------------------------------------
// Mappings
// ------------------------------------------------------------------------------------------------

async function createMapping(source, target) {
    try {
        const m = await api('POST', '/api/mappings', {source, target});
        store.selected = m.id;
        toast(`Mapping ${source.address} → ${target.address} created`);
    } catch (e) {
        toast(e.message, true);
    }
}

function field(label, input) {
    const wrap = document.createElement('label');
    wrap.append(label, input);
    return wrap;
}

function numberInput(value, placeholder) {
    const input = document.createElement('input');
    input.type = 'number';
    input.step = 'any';
    input.placeholder = placeholder || '';
    if (value !== undefined && value !== null) {
        input.value = value;
    }
    return input;
}

function renderDetails() {
    const panel = $('details');
    if (store.selected && store.mappings.has(store.selected)) {
        if (panel.dataset.for === store.selected && panel.contains(document.activeElement)) {
            updateMappingValues(panel, store.mappings.get(store.selected));
            return;
        }
        renderMappingDetails(panel, store.mappings.get(store.selected));
    } else if (store.selectedConnection && store.connections.has(store.selectedConnection)) {
        renderConnectionDetails(panel, store.connections.get(store.selectedConnection));
    } else {
        panel.hidden = true;
        panel.dataset.for = '';
    }
}

function nameOf(ref) {
    const c = store.connections.get(ref.connectionId);
    const tag = (store.tags.get(ref.connectionId) || []).find(t => t.address === ref.address);
    return `${c ? c.name : '?'} · ${tag && tag.name ? tag.name + ' ' : ''}${ref.address}`;
}

function updateMappingValues(panel, m) {
    const values = panel.querySelector('.values');
    if (values) {
        values.textContent = mappingValuesText(m);
    }
}

function mappingValuesText(m) {
    const s = m.state;
    return `source ${format(s.sourceValue)} → target ${format(s.targetValue)} · ${s.status}`
        + (s.cause ? ` (${s.cause})` : '') + (s.since ? ` since ${new Date(s.since).toLocaleTimeString()}` : '')
        + (s.lastTransfer ? ` · last ${new Date(s.lastTransfer).toLocaleTimeString()}` : '')
        + ` · ${s.transfers} transfers`;
}

function renderMappingDetails(panel, m) {
    panel.hidden = false;
    panel.dataset.for = m.id;
    panel.replaceChildren();
    const h = document.createElement('h3');
    h.textContent = `${nameOf(m.source)} → ${nameOf(m.target)}`;
    const values = document.createElement('div');
    values.className = 'row values';
    values.textContent = mappingValuesText(m);

    const t = m.transformation || {};
    const mode = document.createElement('select');
    for (const [value, label] of [['none', 'no transformation'], ['structured', 'offset / scale / round / invert'],
        ['expression', 'expression']]) {
        const option = document.createElement('option');
        option.value = value;
        option.textContent = label;
        mode.append(option);
    }
    mode.value = t.expression ? 'expression' : (t.offset !== undefined || t.scale || t.round || t.invert) ? 'structured' : 'none';
    const offset = numberInput(t.offset, 'offset');
    const in1 = numberInput(t.scale?.in1, 'in 1');
    const out1 = numberInput(t.scale?.out1, 'out 1');
    const in2 = numberInput(t.scale?.in2, 'in 2');
    const out2 = numberInput(t.scale?.out2, 'out 2');
    const round = document.createElement('input');
    round.type = 'checkbox';
    round.checked = !!t.round;
    const invert = document.createElement('input');
    invert.type = 'checkbox';
    invert.checked = !!t.invert;
    const expression = document.createElement('input');
    expression.type = 'text';
    expression.placeholder = 'e.g. round(x * 2764.8)';
    expression.value = t.expression || '';
    const min = numberInput(t.limits?.min, 'min');
    const max = numberInput(t.limits?.max, 'max');
    const structured = document.createElement('div');
    structured.className = 'row';
    structured.append(field('offset ', offset), field('scale ', in1), field('→ ', out1), field(', ', in2), field('→ ', out2),
        field('round ', round), field('invert ', invert));
    const expr = document.createElement('div');
    expr.className = 'row';
    expr.append(field('expression (x = source value) ', expression));
    const limits = document.createElement('div');
    limits.className = 'row';
    limits.append(field('limits ', min), field('– ', max));
    const message = document.createElement('div');
    message.className = 'row error';

    const transformation = () => {
        if (mode.value === 'none') {
            return null;
        }
        const result = {};
        if (mode.value === 'expression') {
            result.expression = expression.value;
        } else {
            if (offset.value !== '') {
                result.offset = Number(offset.value);
            }
            if (in1.value !== '' || in2.value !== '' || out1.value !== '' || out2.value !== '') {
                result.scale = {in1: Number(in1.value), out1: Number(out1.value), in2: Number(in2.value), out2: Number(out2.value)};
            }
            if (round.checked) {
                result.round = true;
            }
            if (invert.checked) {
                result.invert = true;
            }
        }
        if (min.value !== '' || max.value !== '') {
            result.limits = {};
            if (min.value !== '') {
                result.limits.min = Number(min.value);
            }
            if (max.value !== '') {
                result.limits.max = Number(max.value);
            }
        }
        return result;
    };
    const showMode = () => {
        structured.hidden = mode.value !== 'structured';
        expr.hidden = mode.value !== 'expression';
        limits.hidden = mode.value === 'none';
    };
    let timer;
    const validate = () => {
        clearTimeout(timer);
        timer = setTimeout(async () => {
            try {
                const result = await api('POST', '/api/mappings/validate', {id: m.id, source: m.source, target: m.target,
                    enabled: m.enabled, transformation: transformation()});
                message.textContent = result.valid ? '' : result.message;
            } catch (e) {
                message.textContent = e.message;
            }
        }, 250);
    };
    for (const input of [mode, offset, in1, out1, in2, out2, round, invert, expression, min, max]) {
        input.addEventListener('input', () => {
            showMode();
            validate();
        });
    }
    showMode();

    const enabled = document.createElement('input');
    enabled.type = 'checkbox';
    enabled.checked = m.enabled !== false;
    enabled.addEventListener('change', async () => {
        try {
            await api('PUT', `/api/mappings/${m.id}`, {enabled: enabled.checked});
        } catch (e) {
            toast(e.message, true);
        }
    });
    const save = document.createElement('button');
    save.textContent = 'Save transformation';
    save.addEventListener('click', async () => {
        try {
            await api('PUT', `/api/mappings/${m.id}`, {transformation: transformation()});
            toast('Transformation saved');
        } catch (e) {
            message.textContent = e.message;
        }
    });
    const remove = document.createElement('button');
    remove.className = 'danger';
    remove.textContent = 'Delete mapping';
    remove.addEventListener('click', async () => {
        try {
            await api('DELETE', `/api/mappings/${m.id}`);
            store.selected = null;
        } catch (e) {
            toast(e.message, true);
        }
    });
    const close = document.createElement('button');
    close.textContent = 'Close';
    close.addEventListener('click', () => {
        store.selected = null;
        redrawLines();
        renderDetails();
    });
    const actions = document.createElement('div');
    actions.className = 'row';
    actions.append(field('enabled ', enabled), save, remove, close);
    const modeRow = document.createElement('div');
    modeRow.className = 'row';
    modeRow.append(field('transformation ', mode));
    panel.append(h, values, modeRow, structured, expr, limits, message, actions);
}

function renderConnectionDetails(panel, c) {
    panel.hidden = false;
    panel.dataset.for = c.id;
    panel.replaceChildren();
    const h = document.createElement('h3');
    h.textContent = `${c.name} (${c.role === 'scene' ? 'Factory I/O scene' : 'PLC'})`;
    const info = document.createElement('div');
    info.className = 'row';
    const caps = c.state.capabilities || {};
    info.textContent = `${c.connectionString} · ${statusText(c.state)}`
        + (c.state.since ? ` since ${new Date(c.state.since).toLocaleTimeString()}` : '')
        + ` · subscribe: ${caps.subscribe ? 'yes' : 'no'}, browse: ${caps.browse ? 'yes' : 'no'}`
        + ` · poll ${c.pollIntervalMs} ms · ${c.tagCount} tags`;
    const error = document.createElement('div');
    error.className = 'row error';
    error.textContent = c.state.error
        ? c.state.error + (c.state.nextAttempt ? ` · next attempt ${new Date(c.state.nextAttempt).toLocaleTimeString()}` : '')
        : '';
    const edit = document.createElement('button');
    edit.textContent = 'Edit';
    edit.addEventListener('click', () => connectionDialog(c, true, store.simulator));
    const browse = document.createElement('button');
    browse.textContent = 'Browse again';
    browse.addEventListener('click', () => api('POST', `/api/connections/${c.id}/browse`).catch(e => toast(e.message, true)));
    const remove = document.createElement('button');
    remove.className = 'danger';
    remove.textContent = 'Delete connection';
    remove.addEventListener('click', () => deleteConnection(c));
    const close = document.createElement('button');
    close.textContent = 'Close';
    close.addEventListener('click', () => {
        store.selectedConnection = null;
        renderDetails();
    });
    const actions = document.createElement('div');
    actions.className = 'row';
    actions.append(edit, browse, remove, close);
    panel.append(h, info, error, actions);
}

async function deleteConnection(c) {
    try {
        await api('DELETE', `/api/connections/${c.id}`);
    } catch (e) {
        if (e instanceof ApiFailure && e.status === 409 && e.body.details) {
            const list = document.createElement('ul');
            for (const m of e.body.details.mappings) {
                const li = document.createElement('li');
                li.textContent = `${nameOf(m.source)} → ${nameOf(m.target)}`;
                list.append(li);
            }
            const body = document.createElement('div');
            body.append(document.createTextNode(`Deleting '${c.name}' also deletes these mappings:`), list);
            if (await confirm(`Delete '${c.name}'?`, body)) {
                await api('DELETE', `/api/connections/${c.id}?confirm=true`).catch(err => toast(err.message, true));
            }
            return;
        }
        toast(e.message, true);
        return;
    }
    store.selectedConnection = null;
}

// ------------------------------------------------------------------------------------------------
// Header actions
// ------------------------------------------------------------------------------------------------

function wireHeader() {
    $('add-connection').addEventListener('click',
        () => connectionDialog(null, [...store.connections.values()].some(c => c.role === 'scene'), store.simulator));
    $('simulator').addEventListener('change', event => switchSimulator(event.target.value));
    $('watchdog').addEventListener('click', () => {
        const form = $('watchdog-form');
        form.elements.enabled.checked = store.watchdog.enabled;
        form.elements.timeoutMs.value = store.watchdog.timeoutMs;
        $('watchdog-error').textContent = '';
        $('watchdog-dialog').showModal();
    });
    $('watchdog-cancel').addEventListener('click', () => $('watchdog-dialog').close());
    $('watchdog-form').addEventListener('submit', async event => {
        event.preventDefault();
        const form = event.target;
        try {
            store.watchdog = await api('PUT', '/api/watchdog',
                {enabled: form.elements.enabled.checked, timeoutMs: Number(form.elements.timeoutMs.value)});
            $('watchdog-dialog').close();
            renderHeader();
        } catch (e) {
            $('watchdog-error').textContent = e.message;
        }
    });
    $('pause').addEventListener('click', async () => {
        try {
            await api('POST', store.bridge.paused ? '/api/bridge/resume' : '/api/bridge/pause');
        } catch (e) {
            toast(e.message, true);
        }
    });
    $('export').addEventListener('click', async () => {
        if (await confirm('Export the configuration?',
            'The exported file contains the connection strings with their passwords. Keep it as safe as the bridge itself.')) {
            window.location.href = '/api/config';
        }
    });
    $('import').addEventListener('change', async event => {
        const file = event.target.files[0];
        event.target.value = '';
        if (!file) {
            return;
        }
        if (!await confirm('Import this configuration?', 'It replaces all connections, tags and mappings.')) {
            return;
        }
        try {
            await api('PUT', '/api/config', await file.text());
            toast('Configuration imported');
        } catch (e) {
            toast(e.message, true);
        }
    });
    $('plc-search').addEventListener('input', e => {
        store.search.plc = e.target.value;
        render();
    });
    $('scene-search').addEventListener('input', e => {
        store.search.scene = e.target.value;
        render();
    });
    for (const list of [$('plc-list'), $('scene-list')]) {
        list.addEventListener('scroll', () => redrawLines(), {passive: true});
    }
    window.addEventListener('resize', () => redrawLines());
}

wireHeader();
wireMeasurement();
events(onEvent);
