// Shared building blocks for the GPS device pages: status badges, setup guides with copy buttons,
// connection verification, and the edit / link / remove dialogs.
import { api } from '../api.js';
import { GPS } from '../config.js';
import {
    $, $$, alertHtml, badge, busy, closeModal, DASH, esc, fmtAgo, fmtDateTime, fmtNumber, formDialog, icon, label,
    openModal, state, toast,
} from '../ui.js';

export const TYPE_ICON = { TRACKER: 'cpu', ANDROID: 'smartphone', IPHONE: 'tablet-smartphone' };
export const typeLabel = (t) => (t ? label(t) : 'Not specified');

/** Badge for a device's combined state (CONNECTED, OFFLINE, AWAITING_DATA, PENDING, MISSING, DISCOVERED). */
export function stateBadge(d) {
    return badge(d.state);
}

/** "Last communication" cell: relative time with the exact time as a tooltip. */
export function timeCell(iso, { never = 'Never' } = {}) {
    if (!iso) return `<span class="muted">${esc(never)}</span>`;
    return `<span title="${esc(fmtDateTime(iso))}">${esc(fmtAgo(iso))}</span>`;
}

export const accuracyText = (m) => (m === null || m === undefined ? DASH : `± ${fmtNumber(m)} m`);

/** Loads the wizard catalog: verified models, protocol ports, device server values and permission check. */
let catalogPromise = null;
export function loadCatalog({ fresh = false } = {}) {
    if (!catalogPromise || fresh) {
        catalogPromise = api('/api/gps-devices/catalog').catch((err) => {
            catalogPromise = null;
            throw err;
        });
    }
    return catalogPromise;
}

/** Client-side identifier check (the server checks again). Returns an error message or ''. */
export function identifierProblem(type, value) {
    const raw = (value || '').trim();
    if (!raw) return 'Enter the device identifier.';
    if (type === 'TRACKER') {
        const digits = raw.replace(/[\s-]/g, '');
        if (!/^[0-9]{5,20}$/.test(digits)) return 'A tracker identifier is the IMEI or serial number on the device label: 5 to 20 digits.';
        if (digits.length === 15 && !luhn(digits)) return 'This is not a valid IMEI (the last digit does not match). Check the number on the label.';
        return '';
    }
    if (!/^[A-Za-z0-9._-]{4,64}$/.test(raw)) return 'Enter the Device identifier shown in Traccar Client: 4 to 64 letters or digits, no spaces.';
    return '';
}

function luhn(digits) {
    let sum = 0;
    for (let i = 0; i < digits.length; i++) {
        let d = Number(digits[digits.length - 1 - i]);
        if (i % 2 === 1) {
            d *= 2;
            if (d > 9) d -= 9;
        }
        sum += d;
    }
    return sum % 10 === 0;
}

// ---- Setup guide ---------------------------------------------------------------------------

/** Configuration values (with copy buttons), steps and notes for a device. */
export function guideHtml(guide, { compact = false } = {}) {
    if (!guide) return '';
    const fields = guide.fields.map((f) => `<div class="copy-field">
        <span class="copy-label">${esc(f.label)}</span>
        <span class="copy-value"><code>${esc(f.value)}</code>${f.copy ? `<button type="button" class="btn btn-sm btn-ghost" data-copy="${esc(f.value)}" aria-label="Copy ${esc(f.label)}">${icon('copy')}Copy</button>` : ''}</span>
      </div>`).join('');
    const app = guide.appLink ? `<a class="btn btn-primary" href="${esc(guide.appLink)}" target="_blank" rel="noopener noreferrer">${icon('external-link')}Get Traccar Client from ${guide.kind === 'IPHONE' ? 'the App Store' : 'Google Play'}</a>` : '';
    return `${guide.problem ? alertHtml('warning', esc(guide.problem)) : ''}
      <div class="copy-fields">${fields}</div>
      ${app ? `<div class="guide-app">${app}<span class="hint">Free, official Traccar app. No account needed.</span></div>` : ''}
      <ol class="steps-list">${guide.steps.map((s) => `<li>${esc(s)}</li>`).join('')}</ol>
      ${compact ? '' : guide.notes.map((n) => alertHtml('info', esc(n))).join('')}`;
}

/** Wires every [data-copy] button inside root. */
export function wireCopy(root) {
    root.addEventListener('click', async (e) => {
        const b = e.target.closest('[data-copy]');
        if (!b) return;
        const value = b.dataset.copy;
        try {
            await navigator.clipboard.writeText(value);
        } catch {
            const ta = document.createElement('textarea');
            ta.value = value;
            ta.className = 'sr-only';
            document.body.appendChild(ta);
            ta.select();
            document.execCommand('copy');
            ta.remove();
        }
        toast('Copied to clipboard', 'success');
    });
}

// ---- Connection verification ----------------------------------------------------------------

const STAGE_ICON = { DONE: 'circle-check', ACTIVE: 'loader', PENDING: 'circle-dot', ERROR: 'circle-x' };

export function stagesHtml(check) {
    return `<ol class="stages" aria-live="polite">${check.stages.map((s) => `<li class="stage ${s.state.toLowerCase()}">
        <span class="stage-icon">${icon(STAGE_ICON[s.state] || 'circle-dot')}</span>
        <span class="stage-text"><strong>${esc(s.label)}</strong>${s.detail ? `<span>${esc(s.detail)}</span>` : ''}</span>
      </li>`).join('')}</ol>`;
}

export function issuesHtml(issues) {
    if (!issues?.length) return '';
    return issues.map((i) => `<div class="issue ${esc(i.severity)}">
        <h4>${icon(i.severity === 'error' ? 'circle-x' : i.severity === 'warning' ? 'triangle-alert' : 'info')}${esc(i.title)}</h4>
        <ul>${i.steps.map((s) => `<li>${esc(s)}</li>`).join('')}</ul></div>`).join('');
}

export function positionHtml(check) {
    const p = check.latestPosition || check.firstPosition;
    if (!p) return '';
    return `<dl class="dl">
        <dt>First GPS location</dt><dd>${check.firstPosition ? `${check.firstPosition.latitude.toFixed(5)}, ${check.firstPosition.longitude.toFixed(5)} · ${esc(fmtDateTime(check.firstPosition.fixTime))}` : DASH}</dd>
        <dt>Latest GPS location</dt><dd>${check.latestPosition ? `${esc(check.latestPosition.address || `${check.latestPosition.latitude.toFixed(5)}, ${check.latestPosition.longitude.toFixed(5)}`)} · ${esc(fmtAgo(check.latestPosition.fixTime))}` : DASH}</dd>
        <dt>GPS accuracy</dt><dd>${check.latestPosition?.accuracy ? esc(accuracyText(check.latestPosition.accuracy)) : '<span class="muted">Not reported by this device</span>'}</dd>
        <dt>Last communication</dt><dd>${check.lastCommunication ? `${esc(fmtAgo(check.lastCommunication))} · ${esc(fmtDateTime(check.lastCommunication))}` : DASH}</dd>
      </dl>`;
}

/**
 * Polls the connection check while the element is in the page and the tab is visible, without
 * overlapping requests. onResult(check) after each answer. Returns a stop function.
 */
export function pollConnection(deviceId, onResult, onError) {
    let stopped = false;
    let timer = null;
    async function tick() {
        if (stopped) return;
        if (!document.hidden) {
            try {
                const check = await api(`/api/gps-devices/${deviceId}/connection`);
                if (!stopped) onResult(check);
            } catch (err) {
                if (!stopped) onError?.(err);
            }
        }
        if (!stopped) timer = setTimeout(tick, GPS.verifyPollMs);
    }
    const onVisible = () => {
        if (!document.hidden && !stopped) {
            clearTimeout(timer);
            tick();
        }
    };
    document.addEventListener('visibilitychange', onVisible);
    tick();
    return () => {
        stopped = true;
        clearTimeout(timer);
        document.removeEventListener('visibilitychange', onVisible);
    };
}

// ---- Dialogs --------------------------------------------------------------------------------

/** Device fields for the edit dialog (the wizard has its own step-by-step form). */
export async function editDevice(d, onSaved) {
    const catalog = await loadCatalog();
    const manufacturers = catalog.manufacturers.map((m) => ({ value: m.name, label: m.name }));
    if (d.manufacturer && !manufacturers.some((m) => m.value === d.manufacturer)) manufacturers.push({ value: d.manufacturer, label: d.manufacturer });
    const protocols = catalog.protocols.map((p) => ({ value: p.protocol, label: `${p.protocol} · port ${p.port}` }));
    const phone = d.deviceType === 'ANDROID' || d.deviceType === 'IPHONE';
    formDialog({
        title: `Edit ${d.name}`,
        submitLabel: 'Save changes',
        intro: d.registrationStatus === 'REGISTERED' ? alertHtml('info', 'Changes to the name, identifier, SIM and model are also saved on the GPS server.') : '',
        fields: [
            { name: 'deviceType', label: 'Device type', type: 'select', required: true, options: GPS.deviceTypes.map((t) => ({ value: t.value, label: t.label })) },
            { name: 'name', label: 'Device name', required: true, maxlength: 100 },
            { name: 'uniqueId', label: phone ? 'Device identifier (from Traccar Client)' : 'Identifier / IMEI', required: true, maxlength: 64, full: true,
                hint: 'Changing it means the device must report the new identifier.' },
            ...(phone ? [] : [
                { name: 'manufacturer', label: 'Manufacturer', type: 'select', options: manufacturers, blankLabel: '— Other / not listed —' },
                { name: 'model', label: 'Model', maxlength: 60 },
                { name: 'protocol', label: 'Protocol', type: 'select', options: protocols, blankLabel: '— Not set —', full: true,
                    hint: 'The protocol decides the port the tracker must send to. Check your tracker\'s manual.' },
                { name: 'simNumber', label: 'SIM mobile number', type: 'tel', maxlength: 30 },
                { name: 'installationDate', label: 'Installation date', type: 'date' },
            ]),
            ...(phone ? [{ name: 'model', label: 'Phone model', maxlength: 60 }] : []),
            { name: 'description', label: 'Description', type: 'textarea', maxlength: 1000 },
        ],
        values: d,
        onSubmit: async (v) => {
            const problem = identifierProblem(v.deviceType, v.uniqueId);
            if (problem) throw new Error(problem);
            const saved = await api(`/api/gps-devices/${d.id}`, { method: 'PUT', body: { ...v, manufacturer: v.manufacturer ?? null } });
            toast('Device updated', 'success');
            onSaved?.(saved);
        },
    });
}

/** Link (or replace) the vehicle of a device. */
export async function linkVehicle(d, onDone) {
    const vehicles = await api('/api/vehicles/options');
    const taken = new Map();
    for (const v of vehicles) if (v.gpsDeviceId && v.gpsDeviceId !== d.id) taken.set(v.id, v.gpsDeviceName);
    formDialog({
        title: d.vehicle ? `Change vehicle · ${d.name}` : `Link to vehicle · ${d.name}`,
        submitLabel: 'Link vehicle',
        fields: [{
            name: 'vehicleId', label: 'Vehicle', type: 'select', required: true, numeric: true, full: true,
            options: vehicles.filter((v) => v.status !== 'INACTIVE' || v.id === d.vehicle?.id).map((v) => ({
                value: v.id,
                label: `${v.registrationNumber}${v.name ? ` (${v.name})` : ''}${taken.has(v.id) ? ` — has ${taken.get(v.id)}` : ''}`,
            })),
        }, {
            name: 'replaceExisting', label: 'If the vehicle already has a GPS device, replace it', type: 'checkbox',
            hint: 'The replaced device stays in FleetPro, unlinked, with its history.',
        }],
        values: { vehicleId: d.vehicle?.id ?? null },
        onSubmit: async (v) => {
            await api(`/api/gps-devices/${d.id}/vehicle`, { method: 'POST', body: v });
            toast('Vehicle linked', 'success');
            onDone?.();
        },
    });
}

export async function unlinkVehicle(d, onDone) {
    const body = openModal('Unlink vehicle', `<div class="confirm"><span class="state-icon">${icon('unlink')}</span>
        <p>Unlink <strong>${esc(d.name)}</strong> from <strong>${esc(d.vehicle.registrationNumber)}</strong>? The vehicle stops showing live positions
        until another device is linked. Past trips and the link history are kept.</p></div>
      <div class="form-actions"><button type="button" class="btn" data-no>Cancel</button>
        <button type="button" class="btn btn-primary" data-yes>${icon('unlink')}Unlink</button></div>`, { size: 'sm' });
    $('[data-no]', body).addEventListener('click', closeModal);
    $('[data-yes]', body).addEventListener('click', (e) => busy(e.currentTarget, async () => {
        try {
            await api(`/api/gps-devices/${d.id}/vehicle`, { method: 'DELETE' });
            closeModal();
            toast('Vehicle unlinked', 'success');
            onDone?.();
        } catch (err) {
            toast(err.message, 'error');
        }
    }));
}

/**
 * Remove a device. Linked devices must be unlinked first. Administrators may also delete it from the GPS
 * server, which erases its position history there (typed confirmation).
 */
export function removeDevice(d, onDone) {
    if (d.vehicle) {
        const body = openModal('Remove device', `<div class="confirm"><span class="state-icon">${icon('link')}</span>
            <p><strong>${esc(d.name)}</strong> is linked to vehicle <strong>${esc(d.vehicle.registrationNumber)}</strong>. Unlink it first, so the vehicle's
            history stays correct.</p></div>
          <div class="form-actions"><button type="button" class="btn" data-no>Close</button>
            <button type="button" class="btn btn-primary" data-unlink>${icon('unlink')}Unlink vehicle</button></div>`, { size: 'sm' });
        $('[data-no]', body).addEventListener('click', closeModal);
        $('[data-unlink]', body).addEventListener('click', () => {
            closeModal();
            unlinkVehicle(d, onDone);
        });
        return;
    }
    const admin = state.user.admin;
    const onServer = Boolean(d.traccarDeviceId) && d.registrationStatus !== 'MISSING';
    const body = openModal('Remove device', `<form data-remove novalidate>
        <div class="confirm"><span class="state-icon">${icon('trash-2')}</span>
          <p>Remove <strong>${esc(d.name)}</strong> (${esc(d.uniqueId || 'no identifier')}) from FleetPro?
          ${onServer ? 'It is kept on the GPS server with its location history, so it can be added again later.' : ''}</p></div>
        ${onServer && admin ? `<label class="check danger-check"><input type="checkbox" name="server"> Also delete it from the GPS server
            <span class="hint">Permanently erases all of its stored locations on the GPS server. This cannot be undone.</span></label>
          <label data-confirm-wrap hidden><span class="label">Type <strong>DELETE</strong> to confirm</span><input class="input" name="confirm" autocomplete="off"></label>` : ''}
        <div data-error></div>
        <div class="form-actions"><button type="button" class="btn" data-no>Cancel</button>
          <button type="submit" class="btn btn-danger-solid">${icon('trash-2')}Remove device</button></div>
      </form>`, { size: 'sm' });
    const form = $('[data-remove]', body);
    $('[data-no]', form).addEventListener('click', closeModal);
    form.server?.addEventListener('change', () => { $('[data-confirm-wrap]', form).hidden = !form.server.checked; });
    form.addEventListener('submit', (e) => {
        e.preventDefault();
        const server = Boolean(form.server?.checked);
        if (server && form.confirm.value.trim() !== 'DELETE') {
            $('[data-error]', form).innerHTML = alertHtml('error', 'Type DELETE to confirm deleting the device and its history from the GPS server.');
            return;
        }
        busy(form.querySelector('[type=submit]'), async () => {
            try {
                await api(`/api/gps-devices/${d.id}`, { method: 'DELETE', query: { removeFromServer: server } });
                closeModal();
                toast(server ? 'Device removed and deleted from the GPS server' : 'Device removed from FleetPro', 'success');
                onDone?.();
            } catch (err) {
                $('[data-error]', form).innerHTML = alertHtml('error', esc(err.message));
            }
        });
    });
}

/** Import a device found on the GPS server, choosing its type and (optionally) a vehicle. */
export async function importDevice(d, onDone) {
    const vehicles = await api('/api/vehicles/options');
    formDialog({
        title: `Import ${d.name}`,
        submitLabel: 'Import device',
        intro: `<p class="form-intro">This device exists on the GPS server${d.uniqueId ? ` with identifier <code>${esc(d.uniqueId)}</code>` : ''} but is not managed in FleetPro yet.
          Importing keeps it exactly as it is on the server; nothing needs to be reconfigured.</p>`,
        fields: [
            { name: 'deviceType', label: 'Device type', type: 'select', required: true, options: GPS.deviceTypes.map((t) => ({ value: t.value, label: t.label })) },
            { name: 'vehicleId', label: 'Vehicle (optional)', type: 'select', numeric: true, blankLabel: '— Link later —',
                options: vehicles.filter((v) => !v.gpsDeviceId && v.status !== 'INACTIVE').map((v) => ({ value: v.id, label: `${v.registrationNumber}${v.name ? ` (${v.name})` : ''}` })) },
        ],
        values: { deviceType: /iphone|ios/i.test(`${d.name} ${d.model || ''}`) ? 'IPHONE' : /android|phone/i.test(`${d.name} ${d.model || ''}`) ? 'ANDROID' : 'TRACKER' },
        onSubmit: async (v) => {
            await api(`/api/gps-devices/${d.id}/import`, { method: 'POST', body: v });
            toast('Device imported', 'success');
            onDone?.();
        },
    });
}

/** Device type chip: icon and label. */
export function typeHtml(d) {
    if (!d.deviceType) return '<span class="muted">Not specified</span>';
    return `<span class="type-chip">${icon(TYPE_ICON[d.deviceType] || 'cpu', { size: 15 })}${esc(typeLabel(d.deviceType))}</span>`;
}

export const vehicleCell = (d) => (d.vehicle
    ? `<a href="#/vehicles" class="link" data-stop>${esc(d.vehicle.registrationNumber)}</a>${d.vehicle.name ? `<div class="entity-sub">${esc(d.vehicle.name)}</div>` : ''}`
    : '<span class="muted">Unassigned</span>');

export { $$ };
