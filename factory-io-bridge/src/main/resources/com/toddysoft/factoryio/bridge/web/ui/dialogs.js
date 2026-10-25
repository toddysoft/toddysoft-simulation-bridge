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

/** Opens the connection dialog for a new connection, or to edit {@code existing}; resolves when saved or cancelled. */
export async function connectionDialog(existing) {
    const dialog = document.getElementById('connection-dialog');
    const form = document.getElementById('connection-form');
    const error = document.getElementById('connection-error');
    document.getElementById('connection-dialog-title').textContent = existing ? `Edit '${existing.name}'` : 'New connection';
    error.textContent = '';
    form.reset();
    form.elements.role.disabled = !!existing;
    if (existing) {
        form.elements.name.value = existing.name;
        form.elements.role.value = existing.role;
        form.elements.connectionString.value = existing.connectionString;
        form.elements.pollIntervalMs.value = existing.pollIntervalMs;
        form.elements.browseQuery.value = existing.browseQuery || '';
    }
    try {
        const drivers = await api('GET', '/api/drivers');
        const list = document.getElementById('protocols');
        list.replaceChildren(...drivers.protocols.map(p => {
            const option = document.createElement('option');
            option.value = p + '://';
            return option;
        }));
        document.getElementById('protocol-hint').textContent = 'Installed drivers: ' + drivers.protocols.join(', ');
    } catch (e) {
        document.getElementById('protocol-hint').textContent = '';
    }
    document.getElementById('connection-cancel').onclick = () => dialog.close('cancel');
    return new Promise(resolve => {
        form.onsubmit = async event => {
            event.preventDefault();
            const body = {
                name: form.elements.name.value.trim(),
                connectionString: form.elements.connectionString.value.trim(),
            };
            if (!existing) {
                body.role = form.elements.role.value;
            }
            if (form.elements.pollIntervalMs.value) {
                body.pollIntervalMs = Number(form.elements.pollIntervalMs.value);
            }
            if (form.elements.browseQuery.value.trim()) {
                body.browseQuery = form.elements.browseQuery.value.trim();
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
