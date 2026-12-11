// Settings tabs for administration: company profile, users (invitations and reset links), roles, subscription,
// audit log, and (platform administrators) customer organizations and plans.
import { api } from '../api.js';
import { APP } from '../config.js';
import {
    $, $$, alertHtml, avatarHtml, badge, cardHtml, closeModal, confirmDialog, emptyHtml, esc, fmtDate, fmtDateTime, fmtNumber,
    formDialog, icon, label, openModal, options, state, toast,
} from '../ui.js';

const can = (p) => (state.user.permissions || []).includes(p);
const ROLE_TONE = { SUPER_ADMIN: 'error', ADMIN: 'violet', MANAGER: 'info', ACCOUNTANT: 'success', GPS_OPERATOR: 'primary', VIEWER: '' };
const SUB_TONE = { NONE: '', TRIAL: 'info', ACTIVE: 'success', PAST_DUE: 'warning', CANCELLED: 'error' };
const SUB_TEXT = { NONE: 'No subscription', TRIAL: 'Trial', ACTIVE: 'Active', PAST_DUE: 'Payment overdue', CANCELLED: 'Cancelled' };
const PERIOD_TEXT = { MONTHLY: 'per month', QUARTERLY: 'per quarter', YEARLY: 'per year' };

function failed(content, err, retry) {
    content.innerHTML = `<section class="card">${alertHtml('error', esc(err.message))}<div class="form-actions"><button type="button" class="btn" data-retry>${icon('refresh-cw')}Try again</button></div></section>`;
    $('[data-retry]', content).addEventListener('click', retry);
}

/** Shows a one-time link with a copy button. The token is never shown again. */
export function showLinkDialog(issued, { title, who }) {
    const invite = issued.purpose === 'INVITE';
    const value = issued.link || issued.token;
    const body = openModal(title, `
        ${issued.emailed ? alertHtml('success', `The link was emailed to ${esc(who)}.`) : ''}
        <p>${invite ? `Send this invitation link to <strong>${esc(who)}</strong>. They choose their own password with it.`
        : `Send this password reset link to <strong>${esc(who)}</strong>. Their current password keeps working until they use it.`}
        It works once and expires ${esc(fmtDateTime(issued.expiresAt))}.</p>
        <div class="copy-field"><input class="input mono" readonly value="${esc(value)}" aria-label="Link"><button type="button" class="btn" data-copy>${icon('copy')}Copy</button></div>
        ${issued.link ? '' : alertHtml('warning', `No public address is configured (FLEETPRO_PUBLIC_URL), so this is the token only. The person opens <code>${esc(window.location.origin)}/#/${invite ? 'invite' : 'reset'}?token=</code> followed by it.`)}
        <p class="muted small">Share it privately (for example WhatsApp or email to that person only). Anyone with the link can set the password. You will not see this link again; create a new one if it is lost.</p>
        <div class="form-actions"><button type="button" class="btn btn-primary" data-close>Done</button></div>`);
    const input = $('input', body);
    input.select();
    $('[data-copy]', body).addEventListener('click', async () => {
        try {
            await navigator.clipboard.writeText(input.value);
            toast('Link copied', 'success');
        } catch {
            input.select();
            toast('Press Ctrl+C to copy', 'info');
        }
    });
    $('[data-close]', body).addEventListener('click', closeModal);
}

// ---- Company profile -----------------------------------------------------------------------------

export async function company(content) {
    let o;
    try {
        o = await api('/api/organization');
    } catch (err) {
        failed(content, err, () => company(content));
        return;
    }
    content.innerHTML = cardHtml({
        title: 'Company profile', iconName: 'building-2', subtitle: 'Your organization\'s details. Every record in FleetPro belongs to this company only.',
        body: `<form data-form novalidate><div class="form-grid">
            <label><span class="label">Company name <span class="req">*</span></span><input name="name" required maxlength="120" value="${esc(o.name)}"></label>
            <label><span class="label">GSTIN</span><input name="gstin" maxlength="15" value="${esc(o.gstin || '')}" placeholder="33AAAAA0000A1Z5"><span class="hint">15 characters. Shown on reports.</span></label>
            <label><span class="label">Contact person</span><input name="contactName" maxlength="150" value="${esc(o.contactName || '')}"></label>
            <label><span class="label">Contact phone</span><input name="contactPhone" type="tel" maxlength="30" value="${esc(o.contactPhone || '')}"></label>
            <label><span class="label">Contact email</span><input name="contactEmail" type="email" maxlength="150" value="${esc(o.contactEmail || '')}"></label>
            <label class="full"><span class="label">Address</span><textarea name="address" maxlength="300">${esc(o.address || '')}</textarea></label>
          </div><div data-result></div>
          <div class="form-actions"><button type="submit" class="btn btn-primary">${icon('save')}Save profile</button></div></form>`,
    }) + cardHtml({
        title: 'Export company data', iconName: 'download',
        subtitle: 'A ZIP file with one spreadsheet (CSV) per record type: vehicles, drivers, trips, fuel, expenses, maintenance, documents, GPS devices, geofences, alerts, users and the audit log.',
        body: `<p class="muted">Passwords, sign-in links, the GPS server password and the contents of uploaded files are not included. The download is recorded in the audit log.</p>
          <div class="form-actions"><a class="btn" href="/api/organization/export" download>${icon('download')}Download export</a></div>`,
    });
    const form = $('[data-form]', content);
    form.addEventListener('submit', async (e) => {
        e.preventDefault();
        const body = Object.fromEntries(['name', 'gstin', 'contactName', 'contactPhone', 'contactEmail', 'address'].map((k) => [k, form[k].value.trim() || null]));
        try {
            await api('/api/organization', { method: 'PUT', body });
            $('[data-result]', form).innerHTML = alertHtml('success', 'Company profile saved.');
            state.user.organizationName = body.name;
        } catch (err) {
            $('[data-result]', form).innerHTML = alertHtml('error', esc(err.message));
        }
    });
}

// ---- Users ---------------------------------------------------------------------------------------

export async function users(content) {
    let list;
    let roleInfo;
    try {
        [list, roleInfo] = await Promise.all([api('/api/users'), api('/api/auth/roles')]);
    } catch (err) {
        failed(content, err, () => users(content));
        return;
    }
    const assignable = roleInfo.filter((r) => r.role !== 'SUPER_ADMIN' || state.user.superAdmin);
    const roleOpts = assignable.map((r) => ({ value: r.role, label: r.label }));
    const roleLabel = Object.fromEntries(roleInfo.map((r) => [r.role, r.label]));
    const status = (u) => (u.invitationPending ? badge('PENDING', { tone: 'info', text: 'Invited' })
        : badge(u.enabled ? 'ACTIVE' : 'INACTIVE', { text: u.enabled ? 'Active' : 'Deactivated' }));
    content.innerHTML = cardHtml({
        title: 'Users', iconName: 'users',
        subtitle: `${list.length} user${list.length === 1 ? '' : 's'} in ${esc(state.user.organizationName || APP.productName)}. Invite people by link; they choose their own password.`,
        actions: `<button type="button" class="btn btn-primary" data-add>${icon('user-plus')}Invite user</button>`,
        bodyClass: 'flush',
        body: list.length ? `<div class="table-wrap"><table class="data"><thead><tr><th>User</th><th>Role</th><th>Status</th><th>Last sign-in</th><th class="num"><span class="sr-only">Actions</span></th></tr></thead><tbody>
          ${list.map((u, i) => `<tr><td><div class="entity">${avatarHtml(u.fullName || u.username)}<div class="entity-text"><span class="entity-title">${esc(u.fullName || u.username)}${u.username === state.user.username ? ' <span class="tag">You</span>' : ''}</span><span class="entity-sub">${esc(u.username)}${u.email ? ` · ${esc(u.email)}` : ''}</span></div></div></td>
            <td>${badge(u.role, { tone: ROLE_TONE[u.role], text: roleLabel[u.role] || label(u.role) })}</td><td>${status(u)}</td>
            <td class="muted">${u.lastLoginAt ? esc(fmtDateTime(u.lastLoginAt)) : '—'}</td>
            <td class="actions-cell"><div class="row-actions">
              ${u.username === state.user.username || !u.enabled ? '' : `<button type="button" class="btn btn-ghost btn-icon btn-sm" data-link="${i}" aria-label="${u.invitationPending ? 'New invitation link' : 'Password reset link'} for ${esc(u.username)}" data-tooltip="${u.invitationPending ? 'New invitation link' : 'Reset link'}">${icon(u.invitationPending ? 'send' : 'key')}</button>`}
              <button type="button" class="btn btn-ghost btn-icon btn-sm" data-edit="${i}" aria-label="Edit ${esc(u.username)}" data-tooltip="Edit">${icon('pencil')}</button>
              ${u.username === state.user.username ? '' : `<button type="button" class="btn btn-ghost btn-icon btn-sm btn-danger" data-delete="${i}" aria-label="Delete ${esc(u.username)}" data-tooltip="Delete">${icon('trash-2')}</button>`}
            </div></td></tr>`).join('')}
          </tbody></table></div>` : emptyHtml('No users.'),
    });
    const reload = () => users(content);

    $('[data-add]', content).addEventListener('click', () => {
        formDialog({
            title: 'Invite user',
            intro: `<p class="muted">The new user gets a one-time link to choose their own password. You can also set a password yourself instead.</p>`,
            fields: [
                { name: 'username', label: 'Username', required: true, maxlength: 100, autocomplete: 'off', hint: 'Letters, digits, . _ @ - (3–100 characters)' },
                { name: 'fullName', label: 'Full name', maxlength: 150 },
                { name: 'email', label: 'Email', type: 'email', maxlength: 150, hint: 'Optional. Used for the invitation (when email is set up) and alert emails.' },
                { name: 'role', label: 'Role', type: 'select', required: true, options: roleOpts, hint: 'See Roles & permissions.' },
                { name: 'password', label: 'Set a password instead (optional)', type: 'password', minlength: 10, autocomplete: 'new-password', hint: 'Leave blank to send an invitation link.' },
            ],
            values: { role: 'VIEWER' },
            submitLabel: 'Invite',
            onSubmit: async (v) => {
                const created = await api('/api/users', { method: 'POST', body: v });
                // formDialog closes itself after this returns; show the link afterwards.
                setTimeout(() => {
                    reload();
                    if (created.invitation) {
                        showLinkDialog(created.invitation, { title: 'Invitation created', who: created.fullName || created.username });
                    } else {
                        toast('User added', 'success');
                    }
                }, 0);
            },
        });
    });

    $$('[data-link]', content).forEach((b) => b.addEventListener('click', async () => {
        const u = list[Number(b.dataset.link)];
        if (!u.invitationPending && !(await confirmDialog(`Create a password reset link for ${u.username}? Any earlier reset link for this user stops working.`, 'Create link', { title: 'Password reset link', tone: 'primary' }))) return;
        try {
            const issued = await api(`/api/users/${u.id}/link`, { method: 'POST' });
            showLinkDialog(issued, { title: u.invitationPending ? 'New invitation link' : 'Password reset link', who: u.fullName || u.username });
        } catch (err) {
            toast(err.message, 'error');
        }
    }));

    $$('[data-edit]', content).forEach((b) => b.addEventListener('click', () => {
        const u = list[Number(b.dataset.edit)];
        const self = u.username === state.user.username;
        const locked = u.role === 'SUPER_ADMIN' && !state.user.superAdmin;
        formDialog({
            title: `Edit ${u.username}`,
            fields: [
                { name: 'fullName', label: 'Full name', maxlength: 150 },
                { name: 'email', label: 'Email', type: 'email', maxlength: 150 },
                ...(self || locked ? [] : [
                    { name: 'role', label: 'Role', type: 'select', required: true, options: roleOpts },
                    { name: 'enabled', label: 'Account active', type: 'checkbox', hint: 'Deactivated users cannot sign in; their history stays.' },
                    { name: 'password', label: 'New password', type: 'password', minlength: 10, autocomplete: 'new-password',
                        hint: 'Leave blank to keep the current password. Prefer a reset link so only the user knows it.' },
                ]),
            ],
            values: u,
            onSubmit: async (v) => {
                await api(`/api/users/${u.id}`, { method: 'PUT', body: v });
                toast('User updated', 'success');
                reload();
            },
        });
    }));
    $$('[data-delete]', content).forEach((b) => b.addEventListener('click', async () => {
        const u = list[Number(b.dataset.delete)];
        if (!(await confirmDialog(`Delete user ${u.username}? They will no longer be able to sign in. To keep their name on past records, deactivate the account instead.`, 'Delete user', { title: 'Delete user' }))) return;
        try {
            await api(`/api/users/${u.id}`, { method: 'DELETE' });
            toast('User deleted', 'success');
            reload();
        } catch (err) {
            toast(err.message, 'error');
        }
    }));
}

// ---- Roles ---------------------------------------------------------------------------------------

const PERM_TEXT = [
    ['FLEET_VIEW', 'View vehicles, drivers, trips, maintenance and documents'],
    ['FLEET_EDIT', 'Add and change vehicles, drivers, trips, maintenance and documents'],
    ['FINANCE_VIEW', 'View fuel, expenses and trip profitability'],
    ['FINANCE_EDIT', 'Record fuel and expenses'],
    ['GPS_VIEW', 'Live tracking, route history, geofences and alerts'],
    ['GPS_MANAGE', 'Connect GPS devices, draw geofences, set alert rules'],
    ['REPORTS_VIEW', 'Reports and CSV export'],
    ['USERS_MANAGE', 'Invite users, change roles, reset links'],
    ['SETTINGS_MANAGE', 'Company profile, GPS server, branding, subscription'],
    ['AUDIT_VIEW', 'Audit log'],
    ['PLATFORM_ADMIN', 'All customer organizations and plans (platform operator)'],
];

export async function roles(content) {
    let list;
    try {
        list = await api('/api/auth/roles');
    } catch (err) {
        failed(content, err, () => roles(content));
        return;
    }
    const yes = `<span class="yes" aria-label="Allowed">${icon('circle-check', { size: 17 })}</span>`;
    const no = `<span class="no" aria-label="Not allowed">${icon('circle-x', { size: 17 })}</span>`;
    content.innerHTML = cardHtml({
        title: 'Roles & permissions', iconName: 'shield-check',
        subtitle: `Your role: ${badge(state.user.role, { tone: ROLE_TONE[state.user.role], text: state.user.roleLabel })}. Roles are fixed and checked by the server on every request; pages you cannot use are hidden.`,
        bodyClass: 'flush',
        body: `<div class="table-wrap"><table class="data perm-table"><thead><tr><th>Permission</th>${list.map((r) => `<th>${esc(r.label)}</th>`).join('')}</tr></thead>
          <tbody>${PERM_TEXT.map(([p, t]) => `<tr><td>${esc(t)}</td>${list.map((r) => `<td>${r.permissions.includes(p) ? yes : no}</td>`).join('')}</tr>`).join('')}
          <tr><td>Change own password, theme and alert emails</td>${list.map(() => `<td>${yes}</td>`).join('')}</tr></tbody></table></div>`,
    });
}

// ---- Subscription --------------------------------------------------------------------------------

function limitText(max, used) {
    return max == null ? `${fmtNumber(used)} in use · no limit` : `${fmtNumber(used)} of ${fmtNumber(max)}`;
}

function meter(max, used) {
    if (max == null) return '';
    const pct = Math.min(100, Math.round((used / Math.max(1, max)) * 100));
    const tone = pct >= 100 ? 'error' : pct >= 80 ? 'warning' : '';
    return `<div class="meter ${tone}" role="meter" aria-valuemin="0" aria-valuemax="${max}" aria-valuenow="${used}"><span class="w-${Math.round(pct / 5) * 5}"></span></div>`;
}

export function priceText(p) {
    if (!p || p.priceAmount == null) return 'Price set by agreement';
    return `${esc(p.priceCurrency || '')} ${fmtNumber(p.priceAmount, 2)} ${esc(PERIOD_TEXT[p.billingPeriod] || '')}`.trim();
}

export async function subscription(content) {
    let s;
    try {
        s = await api('/api/organization/subscription');
    } catch (err) {
        failed(content, err, () => subscription(content));
        return;
    }
    const p = s.plan;
    content.innerHTML = cardHtml({
        title: 'Subscription', iconName: 'credit-card',
        subtitle: 'Your plan and what is in use. Plans and billing are managed by the FleetPro platform administrator; no payment is taken inside the app.',
        body: `${s.warning ? alertHtml('warning', esc(s.warning)) : ''}
          <div class="sub-summary">
            <div><span class="label">Plan</span><strong>${esc(p ? p.name : 'No plan')}</strong>${p?.description ? `<span class="muted small">${esc(p.description)}</span>` : ''}</div>
            <div><span class="label">Status</span>${badge(s.status, { tone: SUB_TONE[s.status], text: SUB_TEXT[s.status] })}</div>
            <div><span class="label">Price</span><span>${p ? priceText(p) : '—'}</span></div>
            <div><span class="label">${s.status === 'TRIAL' ? 'Trial ends' : 'Paid until'}</span><span>${esc(fmtDate(s.status === 'TRIAL' ? s.trialEndsOn : s.paidUntil) || '—')}</span></div>
          </div>
          <div class="usage-grid">
            ${[['Vehicles', 'truck', p?.maxVehicles, s.usage.vehicles], ['Users', 'users', p?.maxUsers, s.usage.users], ['GPS devices', 'satellite', p?.maxGpsDevices, s.usage.gpsDevices]]
        .map(([t, i, max, used]) => `<div class="usage"><div class="usage-head">${icon(i)}<span>${t}</span><strong>${limitText(max, used)}</strong></div>${meter(max, used)}</div>`).join('')}
          </div>
          ${p ? '' : '<p class="muted small">Without a plan there are no limits.</p>'}
          ${s.billingNote ? `<p class="muted small">Note: ${esc(s.billingNote)}</p>` : ''}`,
    });
}

// ---- Audit log -----------------------------------------------------------------------------------

const AUDIT_ACTIONS = ['CREATE', 'UPDATE', 'DELETE', 'LOGIN', 'LOGIN_FAILED', 'USER_CREATE', 'USER_UPDATE', 'USER_DELETE', 'USER_INVITE',
    'INVITE_ACCEPTED', 'PASSWORD_CHANGE', 'PASSWORD_RESET', 'PASSWORD_RESET_LINK', 'SETTING_UPDATE', 'ORGANIZATION_UPDATE', 'ORGANIZATION_SWITCH'];

export async function audit(content) {
    const filter = { page: 0, action: '', entityType: '', username: '' };
    content.innerHTML = cardHtml({
        title: 'Audit log', iconName: 'scroll-text',
        subtitle: 'Who changed what and when in this organization. Entries cannot be edited or deleted. Passwords and secrets are never recorded.',
        bodyClass: 'flush',
        body: `<div class="filters audit-filters">
            <label><span class="label">Action</span><select data-f="action"><option value="">All actions</option>${AUDIT_ACTIONS.map((a) => `<option value="${a}">${esc(label(a))}</option>`).join('')}</select></label>
            <label><span class="label">Record type</span><input data-f="entityType" maxlength="60" placeholder="e.g. Vehicle"></label>
            <label><span class="label">User</span><input data-f="username" maxlength="100" placeholder="username"></label>
          </div><div data-list></div>`,
    });
    const listEl = $('[data-list]', content);
    const load = async () => {
        listEl.innerHTML = '<div class="state compact"><div class="spinner"></div></div>';
        const q = new URLSearchParams({ page: filter.page, size: 50 });
        for (const k of ['action', 'entityType', 'username']) if (filter[k]) q.set(k, filter[k]);
        let r;
        try {
            r = await api(`/api/audit?${q}`);
        } catch (err) {
            listEl.innerHTML = alertHtml('error', esc(err.message));
            return;
        }
        const pages = Math.max(1, Math.ceil(r.total / r.size));
        listEl.innerHTML = r.items.length ? `<div class="table-wrap"><table class="data audit-table"><thead><tr><th>When</th><th>User</th><th>Action</th><th>Record</th><th>What happened</th></tr></thead><tbody>
            ${r.items.map((e, i) => `<tr><td class="nowrap">${esc(fmtDateTime(e.createdAt))}</td><td>${esc(e.username || '—')}</td><td>${badge(e.action, { tone: /DELETE|FAILED/.test(e.action) ? 'error' : /CREATE|INVITE/.test(e.action) ? 'success' : '' })}</td>
              <td class="muted">${esc(e.entityType || '')}${e.entityId ? ` #${esc(e.entityId)}` : ''}</td>
              <td>${esc(e.summary || '')}${e.changes ? ` <button type="button" class="btn btn-link btn-sm" data-changes="${i}">Details</button>` : ''}${e.ipAddress ? `<span class="muted small block">from ${esc(e.ipAddress)}</span>` : ''}</td></tr>`).join('')}
            </tbody></table></div>
            <div class="pagination full-width"><span class="muted">${fmtNumber(r.total)} entries</span><span class="pager-buttons">
              <button type="button" class="btn btn-sm" data-prev ${filter.page === 0 ? 'disabled' : ''}>${icon('chevron-left')}Previous</button>
              <span class="muted">Page ${filter.page + 1} of ${pages}</span>
              <button type="button" class="btn btn-sm" data-next ${filter.page + 1 >= pages ? 'disabled' : ''}>Next${icon('chevron-right')}</button></span></div>`
            : emptyHtml('No audit entries match.', { iconName: 'scroll-text' });
        $('[data-prev]', listEl)?.addEventListener('click', () => { filter.page--; load(); });
        $('[data-next]', listEl)?.addEventListener('click', () => { filter.page++; load(); });
        $$('[data-changes]', listEl).forEach((b) => b.addEventListener('click', () => {
            const e = r.items[Number(b.dataset.changes)];
            let pretty = e.changes;
            try {
                pretty = JSON.stringify(JSON.parse(e.changes), null, 2);
            } catch {
                // plain text
            }
            openModal(`${label(e.action)} · ${e.entityType || ''}`, `<p class="muted">${esc(e.summary || '')}</p><pre class="code-block">${esc(pretty)}</pre>
              <div class="form-actions"><button type="button" class="btn btn-primary" data-close>Close</button></div>`);
            $('#modal [data-close]').addEventListener('click', closeModal);
        }));
    };
    let t = null;
    $$('[data-f]', content).forEach((el) => el.addEventListener(el.tagName === 'SELECT' ? 'change' : 'input', () => {
        clearTimeout(t);
        t = setTimeout(() => {
            filter[el.dataset.f] = el.value.trim();
            filter.page = 0;
            load();
        }, 300);
    }));
    load();
}

// ---- Platform: organizations ---------------------------------------------------------------------

export async function organizations(content) {
    let orgs;
    let plans;
    try {
        [orgs, plans] = await Promise.all([api('/api/platform/organizations'), api('/api/platform/plans')]);
    } catch (err) {
        failed(content, err, () => organizations(content));
        return;
    }
    const planOpts = plans.filter((p) => p.active).map((p) => ({ value: p.id, label: `${p.name} — ${p.maxVehicles ?? '∞'} vehicles, ${p.maxUsers ?? '∞'} users` }));
    const subOpts = Object.entries(SUB_TEXT).map(([value, l]) => ({ value, label: l }));
    content.innerHTML = cardHtml({
        title: 'Customer organizations', iconName: 'building-2',
        subtitle: `${orgs.length} organization${orgs.length === 1 ? '' : 's'}. Each one's data is separate; you can work inside any of them with the organization switcher in the header.`,
        actions: `<button type="button" class="btn btn-primary" data-add>${icon('plus')}New organization</button>`,
        bodyClass: 'flush',
        body: `<div class="table-wrap"><table class="data"><thead><tr><th>Organization</th><th>Plan</th><th>Subscription</th><th class="num">Vehicles</th><th class="num">Users</th><th class="num">Devices</th><th>Status</th><th class="num"><span class="sr-only">Actions</span></th></tr></thead><tbody>
          ${orgs.map((o, i) => `<tr><td><div class="entity-text"><span class="entity-title">${esc(o.name)}${o.id === state.user.homeOrganizationId ? ' <span class="tag">Yours</span>' : ''}</span><span class="entity-sub">${esc([o.contactName, o.contactEmail, o.contactPhone].filter(Boolean).join(' · ') || '—')}</span></div></td>
            <td>${esc(o.planName || 'No plan')}</td>
            <td>${badge(o.subscriptionStatus, { tone: SUB_TONE[o.subscriptionStatus], text: SUB_TEXT[o.subscriptionStatus] })}${o.warning ? `<span class="muted small block">${esc(o.warning)}</span>` : ''}</td>
            <td class="num">${fmtNumber(o.usage.vehicles)}</td><td class="num">${fmtNumber(o.usage.users)}</td><td class="num">${fmtNumber(o.usage.gpsDevices)}</td>
            <td>${badge(o.status, { tone: o.status === 'ACTIVE' ? 'success' : 'error' })}</td>
            <td class="actions-cell"><div class="row-actions"><button type="button" class="btn btn-ghost btn-icon btn-sm" data-edit="${i}" aria-label="Edit ${esc(o.name)}" data-tooltip="Edit">${icon('pencil')}</button></div></td></tr>`).join('')}
          </tbody></table></div>`,
    });
    const reload = () => organizations(content);
    $('[data-add]', content).addEventListener('click', () => {
        const trial = new Date(Date.now() + 14 * 864e5).toISOString().slice(0, 10);
        formDialog({
            title: 'New organization',
            intro: '<p class="muted">Creates the company and invites its first administrator, who chooses their own password through a one-time link.</p>',
            fields: [
                { type: 'section', label: 'Company' },
                { name: 'name', label: 'Company name', required: true, maxlength: 120 },
                { name: 'contactName', label: 'Contact person', maxlength: 150 },
                { name: 'contactPhone', label: 'Contact phone', type: 'tel', maxlength: 30 },
                { name: 'contactEmail', label: 'Contact email', type: 'email', maxlength: 150 },
                { type: 'section', label: 'Subscription' },
                { name: 'planId', label: 'Plan', type: 'select', options: planOpts, numeric: true, blankLabel: 'No plan (no limits)' },
                { name: 'subscriptionStatus', label: 'Status', type: 'select', required: true, options: subOpts },
                { name: 'trialEndsOn', label: 'Trial ends', type: 'date' },
                { type: 'section', label: 'First administrator' },
                { name: 'adminUsername', label: 'Username', required: true, maxlength: 100, autocomplete: 'off' },
                { name: 'adminFullName', label: 'Full name', maxlength: 150 },
                { name: 'adminEmail', label: 'Email', type: 'email', maxlength: 150 },
            ],
            values: { subscriptionStatus: 'TRIAL', trialEndsOn: trial },
            submitLabel: 'Create organization',
            onSubmit: async (v) => {
                const created = await api('/api/platform/organizations', { method: 'POST', body: v });
                setTimeout(() => {
                    reload();
                    showLinkDialog(created.invitation, { title: `${created.organization.name} created`, who: created.adminUsername });
                }, 0);
            },
        });
    });
    $$('[data-edit]', content).forEach((b) => b.addEventListener('click', () => {
        const o = orgs[Number(b.dataset.edit)];
        formDialog({
            title: `Edit ${o.name}`,
            fields: [
                { type: 'section', label: 'Company' },
                { name: 'name', label: 'Company name', required: true, maxlength: 120 },
                { name: 'contactName', label: 'Contact person', maxlength: 150 },
                { name: 'contactPhone', label: 'Contact phone', type: 'tel', maxlength: 30 },
                { name: 'contactEmail', label: 'Contact email', type: 'email', maxlength: 150 },
                { name: 'status', label: 'Access', type: 'select', required: true, options: [{ value: 'ACTIVE', label: 'Active' }, { value: 'SUSPENDED', label: 'Suspended (nobody can sign in; data kept)' }] },
                { type: 'section', label: 'Subscription (recorded by you; no payment is taken)' },
                { name: 'planId', label: 'Plan', type: 'select', options: plans.filter((p) => p.active || p.id === o.planId).map((p) => ({ value: p.id, label: p.name })), numeric: true, blankLabel: 'No plan (no limits)' },
                { name: 'subscriptionStatus', label: 'Status', type: 'select', required: true, options: subOpts },
                { name: 'trialEndsOn', label: 'Trial ends', type: 'date' },
                { name: 'paidUntil', label: 'Paid until', type: 'date' },
                { name: 'billingNote', label: 'Billing note', type: 'textarea', maxlength: 300, hint: 'Visible to the organization\'s administrators.' },
            ],
            values: o,
            onSubmit: async (v) => {
                await api(`/api/platform/organizations/${o.id}`, { method: 'PUT', body: { ...v, planId: v.planId ?? 0 } });
                toast('Organization updated', 'success');
                reload();
            },
        });
    }));
}

// ---- Platform: plans -----------------------------------------------------------------------------

export async function plans(content) {
    let list;
    try {
        list = await api('/api/platform/plans');
    } catch (err) {
        failed(content, err, () => plans(content));
        return;
    }
    content.innerHTML = cardHtml({
        title: 'Subscription plans', iconName: 'credit-card',
        subtitle: 'Define your own plans: limits are enforced when vehicles, users or GPS devices are added. Prices are only shown to customers; FleetPro takes no payments.',
        actions: `<button type="button" class="btn btn-primary" data-add>${icon('plus')}New plan</button>`,
        bodyClass: 'flush',
        body: list.length ? `<div class="table-wrap"><table class="data"><thead><tr><th>Plan</th><th class="num">Vehicles</th><th class="num">Users</th><th class="num">GPS devices</th><th>Price</th><th class="num">Organizations</th><th>Offered</th><th class="num"><span class="sr-only">Actions</span></th></tr></thead><tbody>
          ${list.map((p, i) => `<tr><td><div class="entity-text"><span class="entity-title">${esc(p.name)}</span><span class="entity-sub">${esc(p.description || '')}</span></div></td>
            <td class="num">${p.maxVehicles ?? '∞'}</td><td class="num">${p.maxUsers ?? '∞'}</td><td class="num">${p.maxGpsDevices ?? '∞'}</td>
            <td>${priceText(p)}</td><td class="num">${fmtNumber(p.organizations)}</td>
            <td>${badge(p.active ? 'ACTIVE' : 'INACTIVE', { text: p.active ? 'Yes' : 'No' })}</td>
            <td class="actions-cell"><div class="row-actions">
              <button type="button" class="btn btn-ghost btn-icon btn-sm" data-edit="${i}" aria-label="Edit ${esc(p.name)}" data-tooltip="Edit">${icon('pencil')}</button>
              ${p.organizations ? '' : `<button type="button" class="btn btn-ghost btn-icon btn-sm btn-danger" data-delete="${i}" aria-label="Delete ${esc(p.name)}" data-tooltip="Delete">${icon('trash-2')}</button>`}
            </div></td></tr>`).join('')}
          </tbody></table></div>` : emptyHtml('No plans yet. Organizations without a plan have no limits.', { iconName: 'credit-card' }),
    });
    const reload = () => plans(content);
    const fields = [
        { name: 'name', label: 'Plan name', required: true, maxlength: 60 },
        { name: 'description', label: 'Description', maxlength: 300 },
        { name: 'maxVehicles', label: 'Max vehicles', type: 'number', min: 1, step: 1, hint: 'Blank = unlimited' },
        { name: 'maxUsers', label: 'Max users', type: 'number', min: 1, step: 1, hint: 'Blank = unlimited' },
        { name: 'maxGpsDevices', label: 'Max GPS devices', type: 'number', min: 1, step: 1, hint: 'Blank = unlimited' },
        { name: 'priceAmount', label: 'Price (optional)', type: 'number', min: 0, step: '0.01', hint: 'Shown to the customer. Blank = by agreement.' },
        { name: 'priceCurrency', label: 'Currency', maxlength: 3, placeholder: 'INR' },
        { name: 'billingPeriod', label: 'Billing period', type: 'select', options: options(['MONTHLY', 'QUARTERLY', 'YEARLY']), blankLabel: '—' },
        { name: 'active', label: 'Offered for new organizations', type: 'checkbox' },
    ];
    $('[data-add]', content).addEventListener('click', () => formDialog({
        title: 'New plan', fields, values: { active: true, priceCurrency: 'INR' }, submitLabel: 'Create plan',
        onSubmit: async (v) => {
            await api('/api/platform/plans', { method: 'POST', body: v });
            toast('Plan created', 'success');
            reload();
        },
    }));
    $$('[data-edit]', content).forEach((b) => b.addEventListener('click', () => {
        const p = list[Number(b.dataset.edit)];
        formDialog({
            title: `Edit ${p.name}`, fields, values: p,
            intro: p.organizations ? `<p class="muted">${p.organizations} organization${p.organizations === 1 ? '' : 's'} use this plan. Lower limits apply only to new additions; nothing existing is removed.</p>` : '',
            onSubmit: async (v) => {
                await api(`/api/platform/plans/${p.id}`, { method: 'PUT', body: v });
                toast('Plan saved', 'success');
                reload();
            },
        });
    }));
    $$('[data-delete]', content).forEach((b) => b.addEventListener('click', async () => {
        const p = list[Number(b.dataset.delete)];
        if (!(await confirmDialog(`Delete the plan ${p.name}?`, 'Delete plan', { title: 'Delete plan' }))) return;
        try {
            await api(`/api/platform/plans/${p.id}`, { method: 'DELETE' });
            toast('Plan deleted', 'success');
            reload();
        } catch (err) {
            toast(err.message, 'error');
        }
    }));
}

export { can };
