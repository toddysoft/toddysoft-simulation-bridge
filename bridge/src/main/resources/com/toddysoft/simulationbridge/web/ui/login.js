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

// The login page (remote access only): sends the password, then opens the UI.

const form = document.getElementById('login-form');
const error = document.getElementById('login-error');

form.addEventListener('submit', async event => {
    event.preventDefault();
    error.textContent = '';
    const button = form.querySelector('button');
    button.disabled = true;
    try {
        const response = await fetch('/api/login', {
            method: 'POST',
            credentials: 'same-origin',
            headers: {'Content-Type': 'application/json', 'X-Bridge-Request': '1'},
            body: JSON.stringify({password: document.getElementById('password').value}),
        });
        if (response.ok) {
            window.location.href = '/';
            return;
        }
        const body = await response.json().catch(() => ({}));
        error.textContent = response.status === 429 ? body.message : 'Wrong password.';
    } catch (e) {
        error.textContent = 'The bridge cannot be reached.';
    } finally {
        button.disabled = false;
    }
});
