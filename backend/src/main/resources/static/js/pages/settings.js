import { api } from '../api.js';
import {
    $, badge, confirmDialog, emptyHtml, errorHtml, esc, formDialog, label, loadingHtml, options, state, toast,
} from '../ui.js';

export const title = ['Settings', 'GPS integration, preferences, users and your account'];

export function render(container, { refreshConfig }) {
    const admin = state.user.admin;
    const tabs = admin
        ? [['traccar', 'Traccar GPS'], ['general', 'General'], ['users', 'Users'], ['account', 'My account']]
        : [['account', 'My account']];
    let current = tabs[0][0];

    container.innerHTML = `
      ${admin ? '' : '<div class="alert info">GPS, general settings and users can only be changed by an administrator.</div>'}
      <div class="tabs" role="tablist">${tabs.map(([k, l]) => `<button type="button" role="tab" data-tab="${k}" class="${k === current ? 'active' : ''}">${esc(l)}</button>`).join('')}</div>
      <div class="panel" data-content></div>`;
    const content = $('[data-content]', container);

    const show = () => ({ traccar, general, users, account })[current]();
    container.querySelectorAll('[data-tab]').forEach((b) => b.addEventListener('click', () => {
        current = b.dataset.tab;
        container.querySelectorAll('[data-tab]').forEach((t) => t.classList.toggle('active', t === b));
        show();
    }));
    show();
    return () => {};

    // ---- Traccar ---------------------------------------------------------------------------
    async function traccar() {
        content.innerHTML = loadingHtml('Loading GPS settings…');
        let s;
        try {
            s = await api('/api/settings/traccar');
        } catch (err) {
            content.innerHTML = errorHtml(err.message);
            $('[data-retry]', content)?.addEventListener('click', traccar);
            return;
        }
        const sourceText = {
            DATABASE: 'Saved on this page (password encrypted in the database)',
            ENVIRONMENT: 'Server environment variables (TRACCAR_URL / TRACCAR_EMAIL / TRACCAR_PASSWORD)',
            NONE: 'Not configured',
        }[s.source];
        content.innerHTML = `
          <h2>Traccar GPS server</h2>
          <p class="muted">FleetPro reads devices and positions from your Traccar server. Use a dedicated Traccar user with
            read-only access to the fleet's devices. The password is sent to the server only when you save or test, is stored
            encrypted, and is never shown again or sent back to any browser.</p>
          <dl class="details">
            <dt>Current source</dt><dd>${esc(sourceText)}</dd>
            <dt>Server URL</dt><dd>${esc(s.url || '—')}</dd>
            <dt>User email</dt><dd>${esc(s.email || '—')}</dd>
            <dt>Password</dt><dd>${s.passwordSet ? '•••••••• (set)' : 'Not set'}</dd>
          </dl>
          ${s.problem ? `<div class="alert error">${esc(s.problem)}</div>` : ''}
          ${!s.encryptionAvailable ? `<div class="alert warn">Saving settings here requires the server variable
            <code>FLEETPRO_ENCRYPTION_KEY</code> (at least 32 random characters). Until it is set, configure Traccar with
            the TRACCAR_* environment variables. You can still test a connection below.</div>` : ''}
          <form data-form novalidate>
            <div class="form-grid">
              <label class="full">Traccar server URL <span class="req">*</span>
                <input name="url" type="url" required maxlength="500" placeholder="https://gps.example.com" value="${esc(s.url || '')}"></label>
              <label>User email <span class="req">*</span>
                <input name="email" required maxlength="150" autocomplete="off" value="${esc(s.email || '')}"></label>
              <label>Password
                <input name="password" type="password" maxlength="200" autocomplete="new-password"
                  placeholder="${s.passwordSet ? 'Leave blank to keep the saved password' : 'Traccar password'}">
                <span class="hint">Required when the URL changes.</span></label>
            </div>
            <div data-result></div>
            <div class="form-actions">
              ${s.source === 'DATABASE' ? '<button type="button" class="btn danger" data-clear>Remove saved settings</button>' : ''}
              <button type="button" class="btn" data-test>Test connection</button>
              <button type="submit" class="btn primary" ${s.encryptionAvailable ? '' : 'disabled'}>Save settings</button>
            </div>
          </form>`;
        const form = $('[data-form]', content);
        const result = $('[data-result]', content);
        const values = () => ({ url: form.url.value.trim(), email: form.email.value.trim(), password: form.password.value });

        $('[data-test]', content).addEventListener('click', async (e) => {
            e.target.disabled = true;
            result.innerHTML = loadingHtml('Testing connection…');
            try {
                const r = await api('/api/settings/traccar/test', { method: 'POST', body: values() });
                result.innerHTML = `<div class="alert ${r.success ? 'ok' : 'error'}">${r.success ? '✔' : '✖'} ${esc(r.message)} <small>(${r.durationMs} ms)</small></div>`;
            } catch (err) {
                result.innerHTML = `<div class="alert error">${esc(err.message)}</div>`;
            } finally {
                e.target.disabled = false;
            }
        });
        form.addEventListener('submit', async (e) => {
            e.preventDefault();
            if (!form.checkValidity()) {
                result.innerHTML = '<div class="alert error">Enter a valid URL and email.</div>';
                return;
            }
            try {
                await api('/api/settings/traccar', { method: 'PUT', body: values() });
                toast('Traccar settings saved', 'ok');
                await refreshConfig();
                traccar();
            } catch (err) {
                result.innerHTML = `<div class="alert error">${esc(err.message)}</div>`;
            }
        });
        $('[data-clear]', content)?.addEventListener('click', async () => {
            if (!(await confirmDialog('Remove the saved Traccar settings? The server environment variables (if any) will be used instead.', 'Remove'))) return;
            try {
                await api('/api/settings/traccar', { method: 'DELETE' });
                toast('Saved Traccar settings removed', 'ok');
                await refreshConfig();
                traccar();
            } catch (err) {
                toast(err.message, 'error');
            }
        });
    }

    // ---- General ---------------------------------------------------------------------------
    async function general() {
        content.innerHTML = loadingHtml();
        let g;
        try {
            g = await api('/api/settings/general');
        } catch (err) {
            content.innerHTML = errorHtml(err.message);
            $('[data-retry]', content)?.addEventListener('click', general);
            return;
        }
        content.innerHTML = `<h2>General</h2>
          <form data-form novalidate>
            <div class="form-grid">
              <label>Currency (ISO code)<input name="currency" required maxlength="3" pattern="[A-Za-z]{3}" value="${esc(g.currency)}">
                <span class="hint">Used to display amounts, e.g. INR, USD, EUR.</span></label>
              <label class="check full"><input type="checkbox" name="demoMode" ${g.demoMode ? 'checked' : ''}>
                Demo GPS mode — show simulated vehicle positions while Traccar is not configured</label>
            </div>
            <div class="alert info">Demo positions are clearly labelled “DEMO” everywhere they appear and are never mixed with
              real GPS data: as soon as Traccar is configured, only real positions are shown.</div>
            <div class="form-actions"><button type="submit" class="btn primary">Save</button></div>
          </form>`;
        const form = $('[data-form]', content);
        form.addEventListener('submit', async (e) => {
            e.preventDefault();
            if (!form.checkValidity()) {
                toast('Currency must be a 3-letter code', 'error');
                return;
            }
            try {
                await api('/api/settings/general', { method: 'PUT', body: { currency: form.currency.value.trim().toUpperCase(), demoMode: form.demoMode.checked } });
                await refreshConfig();
                toast('Settings saved', 'ok');
            } catch (err) {
                toast(err.message, 'error');
            }
        });
    }

    // ---- Users -----------------------------------------------------------------------------
    async function users() {
        content.innerHTML = loadingHtml('Loading users…');
        let list;
        try {
            list = await api('/api/users');
        } catch (err) {
            content.innerHTML = errorHtml(err.message);
            $('[data-retry]', content)?.addEventListener('click', users);
            return;
        }
        content.innerHTML = `<div class="panel-head"><h2>Users</h2><button type="button" class="btn primary" data-add>+ Add user</button></div>
          <p class="muted"><strong>Admin</strong>: everything, including users and settings · <strong>Manager</strong>: add, edit and delete
            fleet records · <strong>Viewer</strong>: read-only.</p>
          ${list.length ? `<table><thead><tr><th>Username</th><th>Name</th><th>Role</th><th>Status</th><th>Actions</th></tr></thead><tbody>
          ${list.map((u, i) => `<tr><td><strong>${esc(u.username)}</strong>${u.username === state.user.username ? ' <small class="muted">(you)</small>' : ''}</td>
            <td>${esc(u.fullName || '—')}</td><td>${esc(label(u.role))}</td><td>${badge(u.enabled ? 'ACTIVE' : 'INACTIVE')}</td>
            <td><div class="actions"><button type="button" class="btn small" data-edit="${i}">Edit</button>
            ${u.username === state.user.username ? '' : `<button type="button" class="btn small danger" data-delete="${i}">Delete</button>`}</div></td></tr>`).join('')}
          </tbody></table>` : emptyHtml('No users.')}`;
        const roles = options(['ADMIN', 'MANAGER', 'VIEWER']);
        $('[data-add]', content).addEventListener('click', () => formDialog({
            title: 'Add user',
            fields: [
                { name: 'username', label: 'Username', required: true, maxlength: 100, autocomplete: 'off', hint: 'Letters, digits, . _ @ - (3–100 characters)' },
                { name: 'fullName', label: 'Full name', maxlength: 150 },
                { name: 'role', label: 'Role', type: 'select', required: true, options: roles },
                { name: 'password', label: 'Initial password', type: 'password', required: true, autocomplete: 'new-password', hint: 'At least 10 characters.' },
            ],
            values: { role: 'VIEWER' },
            submitLabel: 'Add user',
            onSubmit: async (v) => {
                await api('/api/users', { method: 'POST', body: v });
                toast('User added', 'ok');
                users();
            },
        }));
        content.querySelectorAll('[data-edit]').forEach((b) => b.addEventListener('click', () => {
            const u = list[Number(b.dataset.edit)];
            const self = u.username === state.user.username;
            formDialog({
                title: `Edit ${u.username}`,
                fields: [
                    { name: 'fullName', label: 'Full name', maxlength: 150 },
                    ...(self ? [] : [
                        { name: 'role', label: 'Role', type: 'select', required: true, options: roles },
                        { name: 'enabled', label: 'Account enabled', type: 'checkbox' },
                    ]),
                    { name: 'password', label: 'New password', type: 'password', autocomplete: 'new-password',
                        hint: self ? 'Use “My account” to change your own password.' : 'Leave blank to keep the current password. Changing it signs the user out.' },
                ].filter((f) => !(self && f.name === 'password')),
                values: u,
                onSubmit: async (v) => {
                    await api(`/api/users/${u.id}`, { method: 'PUT', body: v });
                    toast('User updated', 'ok');
                    users();
                },
            });
        }));
        content.querySelectorAll('[data-delete]').forEach((b) => b.addEventListener('click', async () => {
            const u = list[Number(b.dataset.delete)];
            if (!(await confirmDialog(`Delete user ${u.username}?`))) return;
            try {
                await api(`/api/users/${u.id}`, { method: 'DELETE' });
                toast('User deleted', 'ok');
                users();
            } catch (err) {
                toast(err.message, 'error');
            }
        }));
    }

    // ---- My account ------------------------------------------------------------------------
    function account() {
        content.innerHTML = `<h2>My account</h2>
          <dl class="details"><dt>Username</dt><dd>${esc(state.user.username)}</dd>
            <dt>Name</dt><dd>${esc(state.user.fullName || '—')}</dd><dt>Role</dt><dd>${esc(label(state.user.role))}</dd></dl>
          <h3>Change password</h3>
          <form data-form novalidate>
            <div class="form-grid">
              <label>Current password<input type="password" name="currentPassword" required autocomplete="current-password"></label>
              <span></span>
              <label>New password<input type="password" name="newPassword" required minlength="10" autocomplete="new-password">
                <span class="hint">At least 10 characters. Your other sessions will be signed out.</span></label>
              <label>Repeat new password<input type="password" name="repeat" required autocomplete="new-password"></label>
            </div>
            <div data-result></div>
            <div class="form-actions"><button type="submit" class="btn primary">Change password</button></div>
          </form>`;
        const form = $('[data-form]', content);
        const result = $('[data-result]', content);
        form.addEventListener('submit', async (e) => {
            e.preventDefault();
            if (form.newPassword.value !== form.repeat.value) {
                result.innerHTML = '<div class="alert error">The new passwords do not match.</div>';
                return;
            }
            if (!form.checkValidity()) {
                result.innerHTML = '<div class="alert error">The new password must be at least 10 characters.</div>';
                return;
            }
            try {
                await api('/api/account/password', { method: 'POST', body: { currentPassword: form.currentPassword.value, newPassword: form.newPassword.value } });
                form.reset();
                result.innerHTML = '<div class="alert ok">Password changed.</div>';
            } catch (err) {
                result.innerHTML = `<div class="alert error">${esc(err.message)}</div>`;
            }
        });
    }
}
