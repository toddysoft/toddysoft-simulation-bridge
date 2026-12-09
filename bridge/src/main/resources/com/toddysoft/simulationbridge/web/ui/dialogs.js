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

// Dialogs: connection create/edit, confirmations, toasts.

import {api} from './api.js';

/** Shows a short message at the bottom of the page. */
export function toast(message, error = false) {
    const node = document.getElementById('toast');
    node.textContent = message;
    node.classList.toggle('error', error);
    node.hidden = false;
    clearTimeout(node.timer);
    node.timer = setTimeout(() => { node.hidden = true; }, error ? 6000 : 2500);
}

/** Asks for confirmation; resolves true or false. {@code body} is text or a node. */
export function confirm(title, body) {
    const dialog = document.getElementById('confirm-dialog');
    document.getElementById('confirm-title').textContent = title;
    const text = document.getElementById('confirm-text');
    text.replaceChildren(typeof body === 'string' ? document.createTextNode(body) : body);
    return new Promise(resolve => {
        dialog.onclose = () => resolve(dialog.returnValue === 'ok');
        dialog.returnValue = '';
        dialog.showModal();
    });
}

// How the scene is reached. The bridge itself only sees a connection string; the
// dialog builds the two Factory I/O forms and recognises them again when editing. Anything else is
// "other", entered as it is.
const SHM = 'factory-io-shm';
const WEB = 'factory-io-web';
const SHM_STRING = SHM + '://localhost';
const WEB_PATTERN = /^factory-io-web:\/\/(\[[^\]]+\]|[^/:?\[\]]+)(?::(\d+))?\/?(\?allow-insecure=true)?$/;

function sceneAccess(connectionString) {
    if (connectionString === SHM_STRING || connectionString === SHM_STRING + '/') {
        return {access: 'shm'};
    }
    const m = WEB_PATTERN.exec(connectionString || '');
    if (m) {
        return {access: 'web', host: m[1], port: m[2] || '', insecure: !!m[3]};
    }
    return {access: 'other'};
}

// OIP's scene: OIP's Modbus TCP server, through whichever modbus-tcp driver is installed. Low word first
// for 32-bit values; the ping reads coil 0, which every OIP scene serves.
const OIP_OPTIONS = '?default-payload-byte-order=LITTLE_ENDIAN_BYTE_SWAP&ping-address=coil:1';
const OIP_PATTERN = /^modbus-tcp:\/\/(\[[^\]]+\]|[^/:?\[\]]+)(?::(\d+))?\/?(\?.*)?$/;

function oipAccess(connectionString) {
    const m = OIP_PATTERN.exec(connectionString || '');
    if (m && (m[3] || '') === OIP_OPTIONS) {
        return {custom: false, host: m[1], port: m[2] || ''};
    }
    return {custom: !!connectionString, host: '', port: ''};
}

function oipString(host, port) {
    return `modbus-tcp://${host.trim() || '127.0.0.1'}:${port || 5020}${OIP_OPTIONS}`;
}

function isLocalHost(host) {
    const h = host.toLowerCase();
    return h === '' || h === 'localhost' || h === '[::1]' || /^127\.\d+\.\d+\.\d+$/.test(h);
}

function webString(host, port, insecure) {
    const h = host.trim() || 'localhost';
    return `${WEB}://${h}${port ? ':' + port : ''}${insecure && !isLocalHost(h) ? '?allow-insecure=true' : ''}`;
}

/**
 * Opens the connection dialog for a new connection, or to edit {@code existing}; resolves with the saved
 * connection or {@code null}. {@code hasScene}: whether there is a scene connection already (a new
 * connection then defaults to a PLC). {@code simulator}: the configuration's simulator, which decides how the
 * scene is reached.
 */
export async function connectionDialog(existing, hasScene = false, simulator = 'factory-io') {
    const oip = simulator === 'oip';
    document.getElementById('role-scene').textContent = oip ? 'Open Industry Project scene' : 'Factory I/O scene';
    const dialog = document.getElementById('connection-dialog');
    const form = document.getElementById('connection-form');
    const f = form.elements;
    const error = document.getElementById('connection-error');
    document.getElementById('connection-dialog-title').textContent = existing ? `Edit '${existing.name}'` : 'New connection';
    error.textContent = '';
    form.reset();
    f.role.disabled = !!existing;
    f.role.value = existing ? existing.role : (hasScene ? 'plc' : 'scene');

    let protocols = [];
    try {
        protocols = (await api('GET', '/api/drivers')).protocols;
    } catch (e) {
        // Without the list every option stays available; saving reports a missing driver.
    }
    const installed = p => protocols.length === 0 || protocols.includes(p);
    f.access[0].disabled = !installed(SHM);
    f.access[1].disabled = !installed(WEB);
    document.getElementById('access-shm').classList.toggle('disabled', !installed(SHM));
    document.getElementById('access-web').classList.toggle('disabled', !installed(WEB));
    document.getElementById('protocol-hint').textContent = protocols.length
        ? 'Installed drivers: ' + protocols.join(', ') + '. Give the protocol and the address, e.g. s7://192.168.0.10.'
        : '';

    if (existing) {
        f.name.value = existing.name;
        f.connectionString.value = existing.connectionString;
        f.pollIntervalMs.value = existing.pollIntervalMs;
        f.browseQuery.value = existing.browseQuery || '';
    }
    const knownOip = oipAccess(existing ? existing.connectionString : '');
    f.oipHost.value = knownOip.host;
    f.oipPort.value = knownOip.port;
    f.oipCustom.checked = knownOip.custom;
    const known = sceneAccess(existing ? existing.connectionString : '');
    let access = existing ? known.access : (installed(SHM) ? 'shm' : 'web');
    if ((access === 'shm' && !installed(SHM)) || (access === 'web' && !installed(WEB))) {
        access = 'other';
    }
    f.access.value = access;
    if (known.access === 'web') {
        f.webHost.value = known.host;
        f.webPort.value = known.port;
        f.webInsecure.checked = known.insecure;
    }

    const update = () => {
        const scene = f.role.value === 'scene';
        const choice = f.access.value;
        document.getElementById('role-hint').textContent = scene
            ? 'The scene appears in the right column; there is one per bridge.'
            : 'PLCs appear in the left column.';
        document.getElementById('scene-access').hidden = !scene || oip;
        document.getElementById('oip-access').hidden = !scene || !oip;
        document.getElementById('web-fields').hidden = !scene || oip || choice !== 'web';
        const custom = oip ? f.oipCustom.checked : choice === 'other';
        document.getElementById('connection-string-field').hidden = scene && !custom;
        document.getElementById('browse-query-field').hidden = scene && (oip || !custom);
        const local = isLocalHost(f.webHost.value.trim());
        f.webInsecure.disabled = local;
        if (local) {
            f.webInsecure.checked = false;
        }
        f.pollIntervalMs.placeholder = scene ? (oip ? '5' : '17') : '50';
        f.pollIntervalMs.min = scene && oip ? '2' : '1';
        f.pollIntervalMs.max = scene && oip ? '100' : '60000';
    };
    for (const name of ['role', 'webHost']) {
        f[name].oninput = update;
    }
    f.role.onchange = update;
    f.oipCustom.onchange = update;
    for (const radio of f.access) {
        radio.onchange = update;
    }
    update();

    const connectionString = () => {
        if (f.role.value === 'scene' && oip) {
            return f.oipCustom.checked ? f.connectionString.value.trim() : oipString(f.oipHost.value, f.oipPort.value);
        }
        if (f.role.value === 'scene' && f.access.value === 'shm') {
            return SHM_STRING;
        }
        if (f.role.value === 'scene' && f.access.value === 'web') {
            return webString(f.webHost.value, f.webPort.value, f.webInsecure.checked);
        }
        return f.connectionString.value.trim();
    };

    document.getElementById('connection-cancel').onclick = () => dialog.close('cancel');
    return new Promise(resolve => {
        form.onsubmit = async event => {
            event.preventDefault();
            const body = {name: f.name.value.trim(), connectionString: connectionString()};
            if (!body.connectionString) {
                error.textContent = 'Enter a connection string, e.g. s7://192.168.0.10.';
                return;
            }
            if (!existing) {
                body.role = f.role.value;
            }
            if (f.pollIntervalMs.value) {
                body.pollIntervalMs = Number(f.pollIntervalMs.value);
            }
            if (f.browseQuery.value.trim() && !document.getElementById('browse-query-field').hidden) {
                body.browseQuery = f.browseQuery.value.trim();
            }
            try {
                const saved = existing
                    ? await api('PUT', `/api/connections/${existing.id}`, body)
                    : await api('POST', '/api/connections', body);
                dialog.close('ok');
                resolve(saved);
            } catch (e) {
                error.textContent = e.message;
            }
        };
        dialog.onclose = () => {
            if (dialog.returnValue !== 'ok') {
                resolve(null);
            }
        };
        dialog.returnValue = '';
        dialog.showModal();
    });
}

/**
 * Asks for OIP's exported I/O list: a path on the bridge's machine (remembered for re-import) or an uploaded
 * file. Resolves with the import's answer, or {@code null} if cancelled.
 */
export function importDialog() {
    const dialog = document.getElementById('import-dialog');
    const form = document.getElementById('import-form');
    const error = document.getElementById('import-error');
    form.reset();
    error.textContent = '';
    document.getElementById('import-cancel').onclick = () => dialog.close('cancel');
    return new Promise(resolve => {
        form.onsubmit = async event => {
            event.preventDefault();
            error.textContent = '';
            const file = form.elements.file.files[0];
            const path = form.elements.path.value.trim();
            try {
                let answer;
                if (path) {
                    answer = await api('POST', '/api/io-list', {path});
                } else if (file) {
                    const response = await fetch('/api/io-list', {method: 'POST', credentials: 'same-origin',
                        headers: {'X-Bridge-Request': '1', 'Content-Type': 'text/csv', 'X-File-Name': file.name},
                        body: await file.text()});
                    answer = await response.json();
                    if (!response.ok) {
                        throw new Error(answer.message || `HTTP ${response.status}`);
                    }
                } else {
                    error.textContent = 'Give the path of the file, or choose it to upload.';
                    return;
                }
                dialog.close('ok');
                resolve(answer);
            } catch (e) {
                error.textContent = e.message;
            }
        };
        dialog.onclose = () => {
            if (dialog.returnValue !== 'ok') {
                resolve(null);
            }
        };
        dialog.returnValue = '';
        dialog.showModal();
    });
}
