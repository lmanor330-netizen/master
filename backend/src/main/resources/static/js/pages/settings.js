import { api } from '../api.js';
import { ACCENT_PRESETS, APP } from '../config.js';
import { applyBranding, refreshGpsStatus } from '../shell.js';
import { setAccent, setTheme, themePreference } from '../theme.js';
import {
    $, $$, alertHtml, avatarHtml, badge, busy, cardHtml, confirmDialog, emptyHtml, errorHtml, esc, formDialog, icon, label, loadingHtml,
    options, state, toast,
} from '../ui.js';
import { pageHead } from './common.js';

const DEFAULT_ACCENT = '#2563EB';

export function render(container, { refreshConfig, params, meta }) {
    const admin = state.user.admin;
    const sections = [
        ...(admin ? [['general', 'General', 'building-2'], ['traccar', 'Traccar GPS', 'satellite']] : []),
        ['appearance', 'Appearance', 'palette'],
        ...(admin ? [['users', 'Users', 'users']] : []),
        ['roles', 'Roles & permissions', 'shield-check'],
        ['account', 'My account', 'user'],
    ];
    let current = sections.some(([k]) => k === params.get('tab')) ? params.get('tab') : sections[0][0];

    container.innerHTML = `
      ${pageHead(meta)}
      ${admin ? '' : alertHtml('info', 'GPS, general settings, branding and users can only be changed by an administrator.')}
      <div class="settings">
        <nav class="settings-nav" aria-label="Settings sections">
          ${sections.map(([k, l, i]) => `<button type="button" data-tab="${k}" class="${k === current ? 'is-active' : ''}" aria-current="${k === current ? 'page' : 'false'}">${icon(i)}${esc(l)}</button>`).join('')}
        </nav>
        <div data-content></div>
      </div>`;
    const content = $('[data-content]', container);
    const views = { general, traccar, appearance, users, roles, account };

    const show = () => {
        applyBranding(); // drop any unsaved accent preview
        content.innerHTML = `<section class="card">${loadingHtml()}</section>`;
        views[current]();
    };
    $$('[data-tab]', container).forEach((b) => b.addEventListener('click', () => {
        current = b.dataset.tab;
        $$('[data-tab]', container).forEach((t) => {
            t.classList.toggle('is-active', t === b);
            t.setAttribute('aria-current', t === b ? 'page' : 'false');
        });
        history.replaceState(null, '', `#/settings?tab=${current}`);
        show();
    }));
    show();
    return () => applyBranding();

    function failed(err, retry) {
        content.innerHTML = `<section class="card">${errorHtml(err.message)}</section>`;
        $('[data-retry]', content)?.addEventListener('click', retry);
    }

    // ---- General ---------------------------------------------------------------------------
    async function general() {
        let g;
        try {
            g = await api('/api/settings/general');
        } catch (err) {
            failed(err, general);
            return;
        }
        content.innerHTML = cardHtml({
            title: 'General', iconName: 'building-2', subtitle: 'Company details, currency and demo data',
            body: `<form data-form novalidate>
              <div class="form-grid">
                <label><span class="label">Company name</span><input name="companyName" maxlength="60" value="${esc(g.companyName || '')}" placeholder="${esc(APP.tagline)}">
                  <span class="hint">Shown under the ${esc(APP.productName)} logo for every user.</span></label>
                <label><span class="label">Currency (ISO code) <span class="req">*</span></span><input name="currency" required maxlength="3" pattern="[A-Za-z]{3}" value="${esc(g.currency)}">
                  <span class="hint">Used to display amounts, e.g. INR, USD, EUR.</span></label>
              </div>
              <div class="form-section">Demo data</div>
              <label class="switch-row"><span class="switch"><input type="checkbox" name="demoMode" ${g.demoMode ? 'checked' : ''}><span class="track"></span></span>
                <span><strong>Demo GPS mode</strong><span class="hint">Show simulated vehicle positions while Traccar is not configured.</span></span></label>
              ${alertHtml('info', 'Demo positions are labelled “DEMO” everywhere they appear and are never mixed with real GPS data: as soon as Traccar is configured, only real positions are shown.')}
              <div data-result></div>
              <div class="form-actions"><button type="submit" class="btn btn-primary">Save changes</button></div>
            </form>`,
        });
        const form = $('[data-form]', content);
        form.addEventListener('submit', async (e) => {
            e.preventDefault();
            const result = $('[data-result]', form);
            if (!form.checkValidity()) {
                form.currency.setAttribute('aria-invalid', 'true');
                result.innerHTML = alertHtml('error', 'Currency must be a 3-letter code such as INR.');
                return;
            }
            await busy(form.querySelector('[type=submit]'), async () => {
                try {
                    await api('/api/settings/general', { method: 'PUT', body: {
                        currency: form.currency.value.trim().toUpperCase(), demoMode: form.demoMode.checked,
                        companyName: form.companyName.value.trim(), accentColor: g.accentColor } });
                    await refreshConfig();
                    refreshGpsStatus();
                    result.innerHTML = '';
                    toast('Settings saved', 'success');
                } catch (err) {
                    result.innerHTML = alertHtml('error', esc(err.message));
                }
            });
        });
    }

    // ---- Traccar ---------------------------------------------------------------------------
    async function traccar() {
        let s;
        try {
            s = await api('/api/settings/traccar');
        } catch (err) {
            failed(err, traccar);
            return;
        }
        const sourceText = {
            DATABASE: 'Saved on this page (password encrypted in the database)',
            ENVIRONMENT: 'Server environment variables (TRACCAR_URL / TRACCAR_EMAIL / TRACCAR_PASSWORD)',
            NONE: 'Not configured',
        }[s.source];
        const connected = s.source !== 'NONE' && !s.problem;
        content.innerHTML = cardHtml({
            title: 'Traccar GPS server', iconName: 'satellite',
            subtitle: 'FleetPro registers GPS devices on your Traccar server and reads their positions. The password stays on the FleetPro server and is never sent to browsers or devices.',
            actions: badge(connected ? 'ACTIVE' : 'INACTIVE', { text: connected ? 'Configured' : s.source === 'NONE' ? 'Not configured' : 'Problem' }),
            body: `<dl class="dl">
                <dt>Current source</dt><dd>${esc(sourceText)}</dd>
                <dt>Server URL</dt><dd>${esc(s.url || '—')}</dd>
                <dt>User email</dt><dd>${esc(s.email || '—')}</dd>
                <dt>Password</dt><dd>${s.passwordSet ? `${icon('lock', { size: 14 })} Set (never shown)` : 'Not set'}</dd>
              </dl>
              ${s.problem ? alertHtml('error', esc(s.problem)) : ''}
              ${!s.encryptionAvailable ? alertHtml('warning', `Saving settings here requires the server variable <code>FLEETPRO_ENCRYPTION_KEY</code>
                (at least 32 random characters). Until it is set, configure Traccar with the TRACCAR_* environment variables. You can still test a connection below.`) : ''}
              <form data-form novalidate>
                <div class="form-section">Connection</div>
                <div class="form-grid">
                  <label class="full"><span class="label">Traccar server URL <span class="req">*</span></span>
                    <input name="url" type="url" required maxlength="500" placeholder="https://gps.example.com" value="${esc(s.url || '')}"></label>
                  <label><span class="label">User email <span class="req">*</span></span>
                    <input name="email" required maxlength="150" autocomplete="off" value="${esc(s.email || '')}"></label>
                  <label><span class="label">Password</span>
                    <input name="password" type="password" maxlength="200" autocomplete="new-password"
                      placeholder="${s.passwordSet ? 'Leave blank to keep the saved password' : 'Traccar password'}">
                    <span class="hint">Sent only when you save or test; stored encrypted. Required when the URL changes.</span></label>
                </div>
                <div data-result></div>
                <div class="form-actions">
                  ${s.source === 'DATABASE' ? `<button type="button" class="btn btn-danger" data-clear>${icon('trash-2')}Remove saved settings</button>` : ''}
                  <span class="spacer"></span>
                  <button type="button" class="btn" data-test>${icon('activity')}Test connection</button>
                  <button type="submit" class="btn btn-primary" ${s.encryptionAvailable ? '' : 'disabled'}>Save settings</button>
                </div>
              </form>`,
        }) + '<div data-gps-device-settings></div>';
        gpsDeviceSettings($('[data-gps-device-settings]', content));
        const form = $('[data-form]', content);
        const result = $('[data-result]', content);
        const values = () => ({ url: form.url.value.trim(), email: form.email.value.trim(), password: form.password.value });
        const invalid = () => {
            $$('[aria-invalid]', form).forEach((el) => el.removeAttribute('aria-invalid'));
            const bad = form.querySelector(':invalid');
            if (!bad) return false;
            bad.setAttribute('aria-invalid', 'true');
            result.innerHTML = alertHtml('error', 'Enter a valid server URL (including https://) and the Traccar user email.');
            bad.focus();
            return true;
        };

        $('[data-test]', content).addEventListener('click', (e) => {
            if (invalid()) return;
            busy(e.currentTarget, async () => {
                result.innerHTML = '';
                try {
                    const r = await api('/api/settings/traccar/test', { method: 'POST', body: values() });
                    result.innerHTML = alertHtml(r.success ? 'success' : 'error', `${esc(r.message)} <span class="muted">(${r.durationMs} ms)</span>`);
                } catch (err) {
                    result.innerHTML = alertHtml('error', esc(err.message));
                }
            });
        });
        form.addEventListener('submit', (e) => {
            e.preventDefault();
            if (invalid()) return;
            busy(form.querySelector('[type=submit]'), async () => {
                try {
                    await api('/api/settings/traccar', { method: 'PUT', body: values() });
                    toast('Traccar settings saved', 'success');
                    await refreshConfig();
                    refreshGpsStatus();
                    traccar();
                } catch (err) {
                    result.innerHTML = alertHtml('error', esc(err.message));
                }
            });
        });
        $('[data-clear]', content)?.addEventListener('click', async () => {
            if (!(await confirmDialog('Remove the saved Traccar settings? The server environment variables (if any) will be used instead.', 'Remove', { title: 'Remove GPS settings' }))) return;
            try {
                await api('/api/settings/traccar', { method: 'DELETE' });
                toast('Saved Traccar settings removed', 'success');
                await refreshConfig();
                refreshGpsStatus();
                traccar();
            } catch (err) {
                toast(err.message, 'error');
            }
        });
    }

    /** Where devices send data (not the REST URL above) and whether FleetPro may register devices. */
    async function gpsDeviceSettings(root) {
        let g;
        try {
            g = await api('/api/settings/gps');
        } catch (err) {
            root.innerHTML = alertHtml('error', `Device connection settings could not be loaded: ${esc(err.message)}`);
            return;
        }
        const sourceLabel = { SETTINGS: 'saved here', ENVIRONMENT: 'server environment variable', DERIVED: 'derived from the Traccar server URL', NONE: 'not set' };
        const ports = Object.entries(g.portOverrides || {}).map(([k, v]) => `${k}=${v}`).join(',');
        root.innerHTML = cardHtml({
            title: 'Device connection', iconName: 'radio-tower',
            subtitle: 'Where GPS trackers and the Traccar Client phone app send their data. This is usually the same host as the Traccar server, but not the same URL: devices use protocol ports, not the web address.',
            body: `<dl class="dl">
                <dt>Device server (trackers)</dt><dd>${g.deviceHost ? `<code>${esc(g.deviceHost)}</code>` : '<span class="muted">Not set</span>'} <span class="muted">(${esc(sourceLabel[g.deviceHostSource])})</span></dd>
                <dt>Phone app server URL</dt><dd>${g.clientUrl ? `<code>${esc(g.clientUrl)}</code>` : '<span class="muted">Not set</span>'} <span class="muted">(${esc(sourceLabel[g.clientUrlSource])})</span></dd>
              </dl>
              <form data-gps-form novalidate>
                <div class="form-grid">
                  <label><span class="label">Device server host</span>
                    <input name="deviceHost" maxlength="253" placeholder="${esc(g.deviceHostSource === 'SETTINGS' ? '' : g.deviceHost || 'gps.example.com')}" value="${esc(g.deviceHostSource === 'SETTINGS' ? g.deviceHost : '')}">
                    <span class="hint">Host name or IP only, without http:// or port. Blank = use the default shown above.</span></label>
                  <label><span class="label">Phone app server URL</span>
                    <input name="clientUrl" maxlength="300" placeholder="${esc(g.clientUrlSource === 'SETTINGS' ? '' : g.clientUrl || 'http://gps.example.com:5055')}" value="${esc(g.clientUrlSource === 'SETTINGS' ? g.clientUrl : '')}">
                    <span class="hint">The OsmAnd port of your Traccar server (5055 by default).</span></label>
                  <label class="full"><span class="label">Protocol port overrides</span>
                    <input name="protocolPorts" maxlength="2000" placeholder="teltonika=5027,gt06=5023" value="${esc(ports)}">
                    <span class="hint">Only if your Traccar server uses non-default ports. Traccar's default ports are used otherwise.</span></label>
                </div>
                <div data-gps-result></div>
                <div class="form-actions">
                  <button type="button" class="btn" data-perm>${icon('shield-check')}Check device permissions</button>
                  <span class="spacer"></span>
                  <button type="submit" class="btn btn-primary">Save device connection</button>
                </div>
              </form>`,
        });
        const form = $('[data-gps-form]', root);
        const result = $('[data-gps-result]', root);
        form.addEventListener('submit', (e) => {
            e.preventDefault();
            busy(form.querySelector('[type=submit]'), async () => {
                try {
                    await api('/api/settings/gps', { method: 'PUT', body: {
                        deviceHost: form.deviceHost.value.trim(), clientUrl: form.clientUrl.value.trim(), protocolPorts: form.protocolPorts.value.trim(),
                    } });
                    toast('Device connection saved', 'success');
                    gpsDeviceSettings(root);
                } catch (err) {
                    result.innerHTML = alertHtml('error', esc(err.message));
                }
            });
        });
        $('[data-perm]', root).addEventListener('click', (e) => busy(e.currentTarget, async () => {
            try {
                const c = await api('/api/settings/gps/permissions', { method: 'POST' });
                if (!c.configured) result.innerHTML = alertHtml('info', 'Connect the Traccar server above first.');
                else if (c.canManageDevices) result.innerHTML = alertHtml('success', `FleetPro can register and update devices on the GPS server${c.administrator ? ' (administrator account)' : ''}. ${esc(c.message || '')}`);
                else if (c.canManageDevices === false) result.innerHTML = alertHtml('warning', `<strong>FleetPro cannot register devices.</strong> ${esc(c.message || '')}`);
                else result.innerHTML = alertHtml('error', esc(c.message || 'The permissions could not be checked.'));
            } catch (err) {
                result.innerHTML = alertHtml('error', esc(err.message));
            }
        }));
    }

    // ---- Appearance ------------------------------------------------------------------------
    async function appearance() {
        let g = null;
        if (admin) {
            try {
                g = await api('/api/settings/general');
            } catch (err) {
                failed(err, appearance);
                return;
            }
        }
        const pref = themePreference();
        const savedAccent = (state.config.accentColor || DEFAULT_ACCENT).toUpperCase();
        let accent = savedAccent;
        const themes = [['light', 'Light', 'sun'], ['dark', 'Dark', 'moon'], ['system', 'System', 'monitor']];
        content.innerHTML = cardHtml({
            title: 'Theme', iconName: 'sun', subtitle: 'Saved in this browser only.',
            body: `<div class="theme-cards" role="radiogroup" aria-label="Theme">${themes.map(([k, l, i]) => `
                <button type="button" class="theme-card${k === pref ? ' is-active' : ''}" data-theme-choice="${k}" role="radio" aria-checked="${k === pref}">
                  <span class="theme-preview ${k}"><i class="pv-side"></i><i class="pv-main"></i></span>
                  <span>${icon(i, { size: 15 })} ${esc(l)}</span></button>`).join('')}</div>`,
        }) + (admin ? cardHtml({
            title: 'Brand colour', iconName: 'palette', subtitle: 'Applies to buttons, links, charts and highlights for every user.',
            body: `<div class="swatches" role="radiogroup" aria-label="Accent colour">
                ${ACCENT_PRESETS.map((c) => `<button type="button" class="swatch-btn c-${c.slice(1)}${c === accent ? ' is-active' : ''}" data-accent="${c}" role="radio" aria-checked="${c === accent}" aria-label="${c}" data-tooltip="${c}"></button>`).join('')}
                <label class="custom-color"><input type="color" data-custom value="${esc(accent.toLowerCase())}" aria-label="Custom colour"><span class="muted" data-accent-code>${esc(accent)}</span></label>
              </div>
              <div class="accent-preview">
                <button type="button" class="btn btn-primary" tabindex="-1">${icon('plus')}Primary button</button>
                <a href="#/settings?tab=appearance" tabindex="-1">Link text</a>
                <span class="badge primary">Badge</span>
                <span class="chip is-active">Selected</span>
              </div>
              <div data-result></div>
              <div class="form-actions">
                <button type="button" class="btn btn-ghost" data-reset>Reset to default</button>
                <span class="spacer"></span>
                <button type="button" class="btn" data-revert disabled>Cancel</button>
                <button type="button" class="btn btn-primary" data-save disabled>Save brand colour</button>
              </div>`,
        }) : cardHtml({
            title: 'Brand colour', iconName: 'palette',
            body: `<p class="muted">Your organisation uses <span class="badge primary">${esc(savedAccent)}</span>. An administrator can change it here.</p>`,
        })) + cardHtml({
            title: 'Customising further', iconName: 'square-pen',
            body: `<p class="muted">Developers can restyle the whole app from <code>css/tokens.css</code> (colours, fonts, spacing, radii, chart colours)
              and change navigation, labels and refresh rates in <code>js/config.js</code>. See “Customising the UI” in the README.</p>`,
        });

        $$('[data-theme-choice]', content).forEach((b) => b.addEventListener('click', () => {
            setTheme(b.dataset.themeChoice);
            $$('[data-theme-choice]', content).forEach((x) => {
                x.classList.toggle('is-active', x === b);
                x.setAttribute('aria-checked', String(x === b));
            });
        }));
        if (!admin) return;

        const preview = (c) => {
            accent = c.toUpperCase();
            setAccent(accent);
            $$('[data-accent]', content).forEach((x) => {
                x.classList.toggle('is-active', x.dataset.accent === accent);
                x.setAttribute('aria-checked', String(x.dataset.accent === accent));
            });
            $('[data-custom]', content).value = accent.toLowerCase();
            $('[data-accent-code]', content).textContent = accent;
            const dirty = accent !== savedAccent;
            $('[data-save]', content).disabled = !dirty;
            $('[data-revert]', content).disabled = !dirty;
        };
        $$('[data-accent]', content).forEach((b) => b.addEventListener('click', () => preview(b.dataset.accent)));
        $('[data-custom]', content).addEventListener('input', (e) => preview(e.target.value));
        $('[data-reset]', content).addEventListener('click', () => preview(DEFAULT_ACCENT));
        $('[data-revert]', content).addEventListener('click', () => preview(savedAccent));
        $('[data-save]', content).addEventListener('click', (e) => busy(e.currentTarget, async () => {
            try {
                await api('/api/settings/general', { method: 'PUT', body: {
                    currency: g.currency, demoMode: g.demoMode, companyName: g.companyName || '', accentColor: accent } });
                await refreshConfig();
                toast('Brand colour saved for all users', 'success');
                appearance();
            } catch (err) {
                $('[data-result]', content).innerHTML = alertHtml('error', esc(err.message));
            }
        }));
    }

    // ---- Users -----------------------------------------------------------------------------
    async function users() {
        let list;
        try {
            list = await api('/api/users');
        } catch (err) {
            failed(err, users);
            return;
        }
        const roles = options(['ADMIN', 'MANAGER', 'VIEWER']);
        const roleTone = { ADMIN: 'violet', MANAGER: 'info', VIEWER: '' };
        content.innerHTML = cardHtml({
            title: 'Users', iconName: 'users', subtitle: `${list.length} user${list.length === 1 ? '' : 's'} can sign in to ${esc(APP.productName)}.`,
            actions: `<button type="button" class="btn btn-primary" data-add>${icon('user-plus')}Add user</button>`,
            bodyClass: 'flush',
            body: list.length ? `<div class="table-wrap"><table class="data"><thead><tr><th>User</th><th>Role</th><th>Status</th><th class="num"><span class="sr-only">Actions</span></th></tr></thead><tbody>
              ${list.map((u, i) => `<tr><td><div class="entity">${avatarHtml(u.fullName || u.username)}<div class="entity-text"><span class="entity-title">${esc(u.fullName || u.username)}${u.username === state.user.username ? ' <span class="tag">You</span>' : ''}</span><span class="entity-sub">${esc(u.username)}</span></div></div></td>
                <td>${badge(u.role, { tone: roleTone[u.role] })}</td><td>${badge(u.enabled ? 'ACTIVE' : 'INACTIVE', { text: u.enabled ? 'Enabled' : 'Disabled' })}</td>
                <td class="actions-cell"><div class="row-actions">
                  <button type="button" class="btn btn-ghost btn-icon btn-sm" data-edit="${i}" aria-label="Edit ${esc(u.username)}" data-tooltip="Edit">${icon('pencil')}</button>
                  ${u.username === state.user.username ? '' : `<button type="button" class="btn btn-ghost btn-icon btn-sm btn-danger" data-delete="${i}" aria-label="Delete ${esc(u.username)}" data-tooltip="Delete">${icon('trash-2')}</button>`}
                </div></td></tr>`).join('')}
              </tbody></table></div>` : emptyHtml('No users.'),
        });
        $('[data-add]', content).addEventListener('click', () => formDialog({
            title: 'Add user',
            fields: [
                { name: 'username', label: 'Username', required: true, maxlength: 100, autocomplete: 'off', hint: 'Letters, digits, . _ @ - (3–100 characters)' },
                { name: 'fullName', label: 'Full name', maxlength: 150 },
                { name: 'role', label: 'Role', type: 'select', required: true, options: roles, hint: 'See Roles & permissions.' },
                { name: 'password', label: 'Initial password', type: 'password', required: true, minlength: 10, autocomplete: 'new-password', hint: 'At least 10 characters.' },
            ],
            values: { role: 'VIEWER' },
            submitLabel: 'Add user',
            onSubmit: async (v) => {
                await api('/api/users', { method: 'POST', body: v });
                toast('User added', 'success');
                users();
            },
        }));
        $$('[data-edit]', content).forEach((b) => b.addEventListener('click', () => {
            const u = list[Number(b.dataset.edit)];
            const self = u.username === state.user.username;
            formDialog({
                title: `Edit ${u.username}`,
                fields: [
                    { name: 'fullName', label: 'Full name', maxlength: 150 },
                    ...(self ? [] : [
                        { name: 'role', label: 'Role', type: 'select', required: true, options: roles },
                        { name: 'enabled', label: 'Account enabled', type: 'checkbox' },
                        { name: 'password', label: 'New password', type: 'password', minlength: 10, autocomplete: 'new-password',
                            hint: 'Leave blank to keep the current password. Changing it signs the user out.' },
                    ]),
                ],
                values: u,
                onSubmit: async (v) => {
                    await api(`/api/users/${u.id}`, { method: 'PUT', body: v });
                    toast('User updated', 'success');
                    users();
                },
            });
        }));
        $$('[data-delete]', content).forEach((b) => b.addEventListener('click', async () => {
            const u = list[Number(b.dataset.delete)];
            if (!(await confirmDialog(`Delete user ${u.username}? They will no longer be able to sign in.`, 'Delete user', { title: 'Delete user' }))) return;
            try {
                await api(`/api/users/${u.id}`, { method: 'DELETE' });
                toast('User deleted', 'success');
                users();
            } catch (err) {
                toast(err.message, 'error');
            }
        }));
    }

    // ---- Roles & permissions ---------------------------------------------------------------
    function roles() {
        const yes = `<span class="yes" aria-label="Allowed">${icon('circle-check', { size: 17 })}</span>`;
        const no = `<span class="no" aria-label="Not allowed">${icon('circle-x', { size: 17 })}</span>`;
        const rows = [
            ['View dashboard, live tracking and records', true, true, true],
            ['View reports and export CSV', true, true, true],
            ['Add, edit and delete vehicles, drivers, trips', true, true, false],
            ['Record fuel, expenses and maintenance', true, true, false],
            ['Start and complete trips, complete services', true, true, false],
            ['Traccar GPS and general settings', true, false, false],
            ['Brand colour and company name', true, false, false],
            ['Add, edit and remove users', true, false, false],
            ['Change own password and theme', true, true, true],
        ];
        content.innerHTML = cardHtml({
            title: 'Roles & permissions', iconName: 'shield-check',
            subtitle: `Your role: ${badge(state.user.role)}. Roles are fixed and enforced by the server; an administrator assigns them under Users.`,
            bodyClass: 'flush',
            body: `<div class="table-wrap"><table class="data perm-table"><thead><tr><th>Permission</th><th>Admin</th><th>Manager</th><th>Viewer</th></tr></thead>
              <tbody>${rows.map(([t, a, m, v]) => `<tr><td>${esc(t)}</td><td>${a ? yes : no}</td><td>${m ? yes : no}</td><td>${v ? yes : no}</td></tr>`).join('')}</tbody></table></div>`,
        });
    }

    // ---- My account ------------------------------------------------------------------------
    function account() {
        const u = state.user;
        content.innerHTML = cardHtml({
            title: 'Profile', iconName: 'user',
            body: `<div class="drawer-hero">${avatarHtml(u.fullName || u.username, 'lg')}<div><h3>${esc(u.fullName || u.username)}</h3>
              <div class="muted">${esc(u.username)}</div><div class="chips">${badge(u.role)}</div></div></div>`,
        }) + cardHtml({
            title: 'Change password', iconName: 'key-round', subtitle: 'Your other sessions will be signed out.',
            body: `<form data-form novalidate>
              <div class="form-grid">
                <label class="full"><span class="label">Current password <span class="req">*</span></span><input type="password" name="currentPassword" required autocomplete="current-password"></label>
                <label><span class="label">New password <span class="req">*</span></span><input type="password" name="newPassword" required minlength="10" autocomplete="new-password">
                  <span class="hint">At least 10 characters.</span></label>
                <label><span class="label">Repeat new password <span class="req">*</span></span><input type="password" name="repeat" required autocomplete="new-password"></label>
              </div>
              <div data-result></div>
              <div class="form-actions"><button type="submit" class="btn btn-primary">Change password</button></div>
            </form>`,
        });
        const form = $('[data-form]', content);
        const result = $('[data-result]', content);
        form.addEventListener('input', (e) => e.target.removeAttribute('aria-invalid'));
        form.addEventListener('submit', (e) => {
            e.preventDefault();
            const bad = form.querySelector(':invalid');
            if (bad) {
                bad.setAttribute('aria-invalid', 'true');
                result.innerHTML = alertHtml('error', bad.name === 'newPassword' && bad.value ? 'The new password must be at least 10 characters.' : 'Fill in all password fields.');
                bad.focus();
                return;
            }
            if (form.newPassword.value !== form.repeat.value) {
                form.repeat.setAttribute('aria-invalid', 'true');
                result.innerHTML = alertHtml('error', 'The new passwords do not match.');
                return;
            }
            busy(form.querySelector('[type=submit]'), async () => {
                try {
                    await api('/api/account/password', { method: 'POST', body: { currentPassword: form.currentPassword.value, newPassword: form.newPassword.value } });
                    form.reset();
                    result.innerHTML = alertHtml('success', 'Password changed.');
                } catch (err) {
                    result.innerHTML = alertHtml('error', esc(err.message));
                }
            });
        });
    }
}
