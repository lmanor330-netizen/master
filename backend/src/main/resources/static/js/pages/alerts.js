// Alerts: history with filters and read state, and the rules that create alerts (thresholds, durations, working
// hours, severity, email) with per-vehicle overrides.
import { api } from '../api.js';
import { can, emptyRefs, lookups } from '../crud.js';
import { refreshAlerts } from '../shell.js';
import {
    $, $$, alertHtml, badge, busy, cardHtml, emptyHtml, errorHtml, esc, fmtAgo, fmtDateTime, fmtNumber, icon, loadingHtml,
    skeletonRows, toast,
} from '../ui.js';
import { pageHead } from './common.js';

const SEVERITY_TONE = { CRITICAL: 'error', WARNING: 'warning', INFO: 'info' };
const severityBadge = (s) => badge(s, { tone: SEVERITY_TONE[s] || '' });
const TYPE_ICON = {
    OVERSPEED: 'gauge', GEOFENCE_ENTER: 'hexagon', GEOFENCE_EXIT: 'hexagon', OFFLINE: 'wifi-off', UNEXPECTED_MOVEMENT: 'siren',
    IDLING: 'hourglass', LONG_STOP: 'octagon-alert', IGNITION_ON: 'key', IGNITION_OFF: 'key', LOW_BATTERY: 'battery-low', LOW_FUEL: 'fuel',
    MAINTENANCE_DUE: 'wrench', DOCUMENT_EXPIRY: 'file-badge', LICENCE_EXPIRY: 'id-card',
};
export const alertIcon = (type) => TYPE_ICON[type] || 'bell';

export async function render(container, { meta, params }) {
    const manage = can('GPS_MANAGE');
    const tab = params.get('tab') === 'rules' ? 'rules' : 'alerts';
    container.innerHTML = `${pageHead(meta)}
      <nav class="tabs detail-tabs" aria-label="Alert sections">
        <a class="${tab === 'alerts' ? 'is-active' : ''}" aria-current="${tab === 'alerts' ? 'page' : 'false'}" href="#/alerts">${icon('bell')}Alerts</a>
        <a class="${tab === 'rules' ? 'is-active' : ''}" aria-current="${tab === 'rules' ? 'page' : 'false'}" href="#/alerts?tab=rules">${icon('sliders-horizontal')}Rules${manage ? '' : ' (view only)'}</a>
      </nav>
      <div data-body></div>`;
    const body = $('[data-body]', container);
    let refs = emptyRefs;
    try {
        refs = await lookups();
    } catch {
        // vehicle names are optional here
    }
    if (tab === 'rules') return rulesTab(body, refs, manage);
    return alertsTab(body, refs, params, manage);
}

// ---- Alert history ----------------------------------------------------------------------------------------------

async function alertsTab(body, refs, params, manage) {
    let types = [];
    try {
        types = (await api('/api/alert-rules')).types;
    } catch {
        // filters still work without labels
    }
    const q = { type: params.get('type') || '', severity: params.get('severity') || '', status: params.get('status') || '', unread: '', vehicleId: params.get('vehicleId') || '', page: 0, size: 25 };
    body.innerHTML = `<section class="card">
        <form class="toolbar" data-filters>
          <label class="field"><span>Type</span><select class="select" name="type"><option value="">All types</option>
            ${types.map((t) => `<option value="${esc(t.type)}"${t.type === q.type ? ' selected' : ''}>${esc(t.label)}</option>`).join('')}</select></label>
          <label class="field"><span>Severity</span><select class="select" name="severity"><option value="">Any</option>
            <option value="CRITICAL">Critical</option><option value="WARNING">Warning</option><option value="INFO">Info</option></select></label>
          <label class="field"><span>Status</span><select class="select" name="status"><option value="">Any</option><option value="OPEN">Still active</option><option value="RESOLVED">Ended</option></select></label>
          <label class="field"><span>Vehicle</span><select class="select" name="vehicleId"><option value="">All vehicles</option>
            ${refs.vehicleOptions.map((o) => `<option value="${esc(o.value)}"${String(o.value) === q.vehicleId ? ' selected' : ''}>${esc(o.label)}</option>`).join('')}</select></label>
          <label class="check"><input type="checkbox" name="unread"> Unread only</label>
          <span class="spacer"></span>
          ${manage ? `<button class="btn" type="button" data-check title="Run the alert checks now instead of waiting for the next automatic check">${icon('rotate-ccw')}Check now</button>` : ''}
          <button class="btn" type="button" data-read-all>${icon('check-check')}Mark all read</button>
        </form>
        <div class="table-wrap"><table class="data"><thead><tr><th>Severity</th><th>Alert</th><th class="hide-sm">Vehicle</th><th>When</th><th class="hide-sm">Status</th></tr></thead>
          <tbody data-rows></tbody></table></div>
        <div class="pagination" data-pager></div>
      </section>
      <p class="muted small page-note">GPS alerts are created only from real positions reported by your GPS server (never from demo data), and sensor alerts only for devices that report that sensor. Alerts are checked every 30 seconds; maintenance and expiry alerts hourly.</p>`;
    const form = $('[data-filters]', body);
    const rows = $('[data-rows]', body);
    form.severity.value = q.severity;
    form.status.value = q.status;
    let alive = true;

    async function load() {
        rows.innerHTML = skeletonRows(5, 6);
        try {
            const query = Object.fromEntries(Object.entries(q).filter(([, v]) => v !== '' && v !== null));
            const page = await api('/api/alerts', { query });
            if (!alive) return;
            if (!page.items.length) {
                rows.innerHTML = `<tr><td colspan="5">${emptyHtml(q.type || q.severity || q.status || q.unread || q.vehicleId ? 'No alerts match these filters.' : 'No alerts yet. They appear here when a rule is triggered.', { title: 'No alerts', iconName: 'bell' })}</td></tr>`;
            } else {
                rows.innerHTML = page.items.map((a) => `<tr class="is-clickable${a.read ? '' : ' is-unread'}" data-id="${a.id}" data-link="${esc(a.link || '')}" tabindex="0">
                    <td>${severityBadge(a.severity)}</td>
                    <td><div class="alert-cell"><span class="feed-icon ${a.severity === 'CRITICAL' ? 'critical' : a.severity === 'WARNING' ? 'warning' : 'info'}">${icon(alertIcon(a.type))}</span>
                      <div><strong>${esc(a.title)}</strong>${a.read ? '' : ' <span class="unread-dot" title="Unread" aria-label="Unread"></span>'}<div class="muted small">${esc(a.typeLabel)}${a.message ? ` · ${esc(a.message)}` : ''}</div></div></div></td>
                    <td class="hide-sm">${a.vehicleId ? `<a href="#/vehicle?id=${a.vehicleId}">${esc(a.registrationNumber || `Vehicle ${a.vehicleId}`)}</a>` : '—'}</td>
                    <td title="${esc(fmtDateTime(a.occurredAt))}">${esc(fmtAgo(a.occurredAt))}<div class="muted small">${esc(fmtDateTime(a.occurredAt))}</div></td>
                    <td class="hide-sm">${a.open ? '<span class="badge warning">Active</span>' : '<span class="badge">Ended</span>'}</td></tr>`).join('');
            }
            const pages = Math.max(1, Math.ceil(page.total / page.size));
            $('[data-pager]', body).innerHTML = `<span class="muted small">${fmtNumber(page.total)} alert${page.total === 1 ? '' : 's'}</span>
              <span class="pages"><button class="btn btn-sm" type="button" data-pg="-1"${q.page === 0 ? ' disabled' : ''}>${icon('chevron-left')}Previous</button>
              <span class="muted small">Page ${q.page + 1} of ${pages}</span>
              <button class="btn btn-sm" type="button" data-pg="1"${q.page + 1 >= pages ? ' disabled' : ''}>Next${icon('chevron-right')}</button></span>`;
            $$('[data-pg]', body).forEach((b) => b.addEventListener('click', () => {
                q.page += Number(b.dataset.pg);
                load();
            }));
        } catch (err) {
            rows.innerHTML = `<tr><td colspan="5">${errorHtml(err.message)}</td></tr>`;
        }
    }

    async function open(row) {
        const id = Number(row.dataset.id);
        if (row.classList.contains('is-unread')) {
            try {
                await api('/api/notifications/read', { method: 'POST', body: { ids: [id] } });
                refreshAlerts();
            } catch {
                // reading still works
            }
        }
        if (row.dataset.link) window.location.hash = row.dataset.link;
        else load();
    }

    rows.addEventListener('click', (e) => {
        if (e.target.closest('a')) return;
        const row = e.target.closest('tr[data-id]');
        if (row) open(row);
    });
    rows.addEventListener('keydown', (e) => {
        const row = e.target.closest('tr[data-id]');
        if (row && (e.key === 'Enter' || e.key === ' ')) {
            e.preventDefault();
            open(row);
        }
    });
    form.addEventListener('change', () => {
        const v = new FormData(form);
        q.type = v.get('type') || '';
        q.severity = v.get('severity') || '';
        q.status = v.get('status') || '';
        q.vehicleId = v.get('vehicleId') || '';
        q.unread = form.elements.unread.checked ? 'true' : '';
        q.page = 0;
        load();
    });
    form.addEventListener('submit', (e) => e.preventDefault());
    $('[data-read-all]', body).addEventListener('click', (e) => busy(e.currentTarget, async () => {
        await api('/api/notifications/read-all', { method: 'POST' });
        toast('All alerts marked as read', 'success');
        refreshAlerts();
        load();
    }));
    $('[data-check]', body)?.addEventListener('click', (e) => busy(e.currentTarget, async () => {
        try {
            const r = await api('/api/alerts/evaluate', { method: 'POST' });
            toast(r.raised ? `${r.raised} new alert${r.raised === 1 ? '' : 's'}` : 'Checked: no new alerts', r.raised ? 'warning' : 'success');
            refreshAlerts();
            load();
        } catch (err) {
            toast(err.message, 'error');
        }
    }));
    load();
    return () => {
        alive = false;
    };
}

// ---- Rules ------------------------------------------------------------------------------------------------------

function ruleInputs(view, rule, manage, prefix = '') {
    const dis = manage ? '' : ' disabled';
    return `${view.thresholdUnit ? `<label class="field compact"><span>Threshold (${esc(view.thresholdUnit)})</span>
          <input class="input input-sm" type="number" min="0" max="100000" step="any" name="${prefix}threshold" value="${rule.threshold ?? ''}"${dis}></label>` : ''}
      ${view.durationUsed ? `<label class="field compact"><span>After (minutes)</span>
          <input class="input input-sm" type="number" min="1" max="10080" step="1" name="${prefix}durationMinutes" value="${rule.durationMinutes ?? ''}"${dis}></label>` : ''}
      ${view.hoursUsed ? `<label class="field compact"><span>Allowed from</span><select class="select select-sm" name="${prefix}startHour"${dis}>
            ${Array.from({ length: 24 }, (_, h) => `<option value="${h}"${h === rule.startHour ? ' selected' : ''}>${String(h).padStart(2, '0')}:00</option>`).join('')}</select></label>
          <label class="field compact"><span>until</span><select class="select select-sm" name="${prefix}endHour"${dis}>
            ${Array.from({ length: 24 }, (_, h) => `<option value="${h}"${h === rule.endHour ? ' selected' : ''}>${String(h).padStart(2, '0')}:00</option>`).join('')}</select></label>` : ''}
      <label class="field compact"><span>Severity</span><select class="select select-sm" name="${prefix}severity"${dis}>
        ${['INFO', 'WARNING', 'CRITICAL'].map((s) => `<option value="${s}"${s === rule.severity ? ' selected' : ''}>${s.charAt(0) + s.slice(1).toLowerCase()}</option>`).join('')}</select></label>`;
}

function readRule(form, view, prefix = '') {
    const el = (n) => form.elements[prefix + n];
    const body = { severity: el('severity').value };
    if (view.thresholdUnit && el('threshold').value !== '') body.threshold = Number(el('threshold').value);
    if (view.durationUsed && el('durationMinutes').value !== '') body.durationMinutes = Number(el('durationMinutes').value);
    if (view.hoursUsed) {
        body.startHour = Number(el('startHour').value);
        body.endHour = Number(el('endHour').value);
    }
    return body;
}

async function rulesTab(body, refs, manage) {
    body.innerHTML = loadingHtml();
    let data;
    let prefs = null;
    try {
        [data, prefs] = await Promise.all([api('/api/alert-rules'), api('/api/account/preferences').catch(() => null)]);
    } catch (err) {
        body.innerHTML = errorHtml(err.message);
        return;
    }
    const regOf = new Map(refs.vehicles.map((v) => [v.id, v.registrationNumber]));
    const group = (g) => data.rules.filter((r) => r.group === g);
    const ruleCard = (view) => {
        const r = view.rule;
        return `<form class="rule" data-rule="${esc(view.type)}">
          <div class="rule-head">
            <label class="switch"><input type="checkbox" name="enabled"${r.enabled ? ' checked' : ''}${manage ? '' : ' disabled'} aria-label="Turn ${esc(view.label)} alerts on or off"><span class="track"></span></label>
            <span class="feed-icon ${r.severity === 'CRITICAL' ? 'critical' : r.severity === 'WARNING' ? 'warning' : 'info'}">${icon(alertIcon(view.type))}</span>
            <div class="grow"><strong>${esc(view.label)}</strong>${r.customized ? '' : ' <span class="badge no-dot">Default</span>'}<div class="muted small">${esc(view.description)}</div></div>
          </div>
          <div class="rule-fields">${ruleInputs(view, r, manage)}
            <label class="check compact" title="${data.emailConfigured ? '' : 'Email is not set up on the server'}"><input type="checkbox" name="notifyEmail"${r.notifyEmail ? ' checked' : ''}${manage ? '' : ' disabled'}> Email</label>
            ${manage ? `<button class="btn btn-sm btn-primary" type="submit">Save</button>${r.customized ? '<button class="btn btn-sm" type="button" data-reset>Reset to default</button>' : ''}` : ''}
          </div>
          ${view.overrides.length || manage ? `<div class="rule-overrides">
            ${view.overrides.map((o) => `<div class="override"><span>${icon('truck')}<strong>${esc(o.registrationNumber || regOf.get(o.rule.vehicleId) || `Vehicle ${o.rule.vehicleId}`)}</strong>:
                ${o.rule.enabled ? '' : 'off · '}${o.rule.threshold != null && view.thresholdUnit ? `${esc(String(o.rule.threshold))} ${esc(view.thresholdUnit)} · ` : ''}${o.rule.durationMinutes != null && view.durationUsed ? `${o.rule.durationMinutes} min · ` : ''}${esc(o.rule.severity.toLowerCase())}</span>
                ${manage ? `<button class="btn btn-sm" type="button" data-remove-override="${o.rule.vehicleId}">Remove</button>` : ''}</div>`).join('')}
            ${manage ? `<details class="override-add"><summary>Different setting for one vehicle</summary>
                <div class="rule-fields"><label class="field compact"><span>Vehicle</span><select class="select select-sm" name="o_vehicle"><option value="">Choose…</option>
                  ${refs.vehicleOptions.map((v) => `<option value="${esc(v.value)}">${esc(v.label)}</option>`).join('')}</select></label>
                  <label class="check compact"><input type="checkbox" name="o_enabled" checked> On</label>
                  ${ruleInputs(view, r, manage, 'o_')}
                  <button class="btn btn-sm" type="button" data-add-override>Add</button></div></details>` : ''}
          </div>` : ''}
        </form>`;
    };
    body.innerHTML = `${prefs ? cardHtml({
        title: 'Your alert emails', iconName: 'mail',
        body: `<label class="check"><input type="checkbox" data-pref${prefs.alertEmails ? ' checked' : ''}${prefs.email ? '' : ' disabled'}> Email me about alerts whose rule has Email turned on</label>
          <p class="muted small">${prefs.email ? `Sent to ${esc(prefs.email)}.` : 'Your user has no email address; an administrator can add one under Settings → Users.'}
          ${data.emailConfigured ? '' : ' Email sending is not set up on this server yet (an administrator sets an SMTP server in the deployment settings), so alerts are shown in the app only.'}</p>`,
    }) : ''}
      ${manage ? '' : alertHtml('info', 'You can see the alert rules. A Fleet Manager, GPS Operator or administrator can change them.', 'info')}
      ${cardHtml({ title: 'GPS alerts', iconName: 'satellite', subtitle: 'From live positions, every 30 seconds', body: group('GPS').map(ruleCard).join('') })}
      ${cardHtml({ title: 'Fleet alerts', iconName: 'calendar', subtitle: 'From maintenance schedules and documents, hourly. Threshold = days before the due or expiry date.', body: group('FLEET').map(ruleCard).join('') })}`;

    $('[data-pref]', body)?.addEventListener('change', async (e) => {
        try {
            await api('/api/account/preferences', { method: 'PUT', body: { alertEmails: e.target.checked } });
            toast(e.target.checked ? 'Alert emails turned on' : 'Alert emails turned off', 'success');
        } catch (err) {
            e.target.checked = !e.target.checked;
            toast(err.message, 'error');
        }
    });
    const reload = () => rulesTab(body, refs, manage);
    $$('[data-rule]', body).forEach((form) => {
        const view = data.rules.find((r) => r.type === form.dataset.rule);
        const save = async (extra = {}) => {
            await api(`/api/alert-rules/${view.type}`, { method: 'PUT', body: { ...readRule(form, view), enabled: form.elements.enabled.checked, notifyEmail: form.elements.notifyEmail.checked, ...extra } });
        };
        form.addEventListener('submit', (e) => {
            e.preventDefault();
            busy(form.querySelector('button[type=submit]'), async () => {
                try {
                    await save();
                    toast(`${view.label}: saved`, 'success');
                    reload();
                } catch (err) {
                    toast(err.message, 'error');
                }
            });
        });
        form.elements.enabled.addEventListener('change', async () => {
            try {
                await save();
                toast(`${view.label} alerts turned ${form.elements.enabled.checked ? 'on' : 'off'}`, 'success');
            } catch (err) {
                form.elements.enabled.checked = !form.elements.enabled.checked;
                toast(err.message, 'error');
            }
        });
        $('[data-reset]', form)?.addEventListener('click', async () => {
            await api(`/api/alert-rules/${view.type}`, { method: 'DELETE' });
            toast(`${view.label}: back to default`, 'success');
            reload();
        });
        $$('[data-remove-override]', form).forEach((b) => b.addEventListener('click', async () => {
            await api(`/api/alert-rules/${view.type}/vehicles/${b.dataset.removeOverride}`, { method: 'DELETE' });
            toast('Vehicle setting removed', 'success');
            reload();
        }));
        $('[data-add-override]', form)?.addEventListener('click', async (e) => {
            const vehicleId = form.elements.o_vehicle.value;
            if (!vehicleId) {
                toast('Choose a vehicle', 'warning');
                return;
            }
            await busy(e.currentTarget, async () => {
                try {
                    await api(`/api/alert-rules/${view.type}/vehicles/${vehicleId}`, { method: 'PUT', body: { ...readRule(form, view, 'o_'), enabled: form.elements.o_enabled.checked } });
                    toast('Vehicle setting added', 'success');
                    reload();
                } catch (err) {
                    toast(err.message, 'error');
                }
            });
        });
    });
}
