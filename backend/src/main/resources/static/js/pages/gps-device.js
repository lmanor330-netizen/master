// GPS device details (#/gps-device?id=N): status, hardware, vehicle link and history, sensors, setup
// instructions, troubleshooting (live connection check) and the device's event history.
import { can } from '../crud.js';
import { api } from '../api.js';
import {
    $, alertHtml, badge, busy, cardHtml, DASH, emptyHtml, errorHtml, esc, fmtDate, fmtDateTime, fmtNumber, icon, label,
    loadingHtml, state, toast,
} from '../ui.js';
import { pageHead } from './common.js';
import {
    accuracyText, editDevice, guideHtml, importDevice, issuesHtml, linkVehicle, positionHtml, removeDevice, stagesHtml,
    stateBadge, timeCell, typeHtml, unlinkVehicle, wireCopy,
} from './gps-common.js';

const dl = (rows) => `<dl class="dl">${rows.filter(([, v]) => v !== undefined).map(([k, v]) =>
    `<dt>${esc(k)}</dt><dd>${v === null || v === '' ? DASH : v}</dd>`).join('')}</dl>`;

const EVENT_LABELS = {
    CREATED: 'Added', REGISTERED: 'Registered on GPS server', REGISTRATION_FAILED: 'Registration failed', PERMISSION: 'Permission problem',
    UPDATED: 'Edited', UPDATE_FAILED: 'Edit failed', LINKED: 'Linked to vehicle', UNLINKED: 'Unlinked from vehicle', IMPORTED: 'Imported',
    BULK_IMPORT: 'Bulk import', REMOVED: 'Removed', DELETE_FAILED: 'Delete failed', MISSING: 'Missing on GPS server',
    RESTORED: 'Back on GPS server', DISCOVERED_REMOVED: 'Gone from GPS server', FIRST_FIX: 'First GPS position', SYNC: 'Sync',
};

export async function render(container, { meta, params }) {
    const id = Number(params.get('id'));
    if (!id) {
        window.location.hash = '#/gps-devices';
        return null;
    }
    let destroyed = false;
    wireCopy(container);

    async function load() {
        let detail;
        let live = null;
        try {
            [detail, live] = await Promise.all([
                api(`/api/gps-devices/${id}`),
                api('/api/live').catch(() => null),
            ]);
        } catch (err) {
            if (destroyed) return;
            container.innerHTML = `${pageHead(meta)}${err.status === 404
                ? emptyHtml('This GPS device does not exist or was removed.', { title: 'Device not found', iconName: 'satellite',
                    action: '<a class="btn btn-sm" href="#/gps-devices">Back to GPS devices</a>' })
                : errorHtml(err.message)}`;
            $('[data-retry]', container)?.addEventListener('click', load);
            return;
        }
        if (destroyed) return;
        draw(detail, live?.vehicles?.find((v) => v.gpsDeviceId === id) || null);
    }

    function draw({ device: d, guide, assignments, history }, liveVehicle) {
        const canEdit = can('GPS_MANAGE');
        const discovered = d.state === 'DISCOVERED';
        const actions = canEdit ? `
            ${discovered ? `<button type="button" class="btn btn-primary" data-import>${icon('download')}Import device</button>` : `
            <button type="button" class="btn" data-edit>${icon('pencil')}Edit</button>
            <button type="button" class="btn" data-sync>${icon('refresh-cw')}Sync</button>
            ${d.registrationStatus === 'PENDING' ? `<button type="button" class="btn btn-primary" data-retry-reg>${icon('radio-tower')}Register on GPS server</button>` : ''}
            ${d.vehicle ? `<button type="button" class="btn" data-unlink>${icon('unlink')}Unlink</button>` : `<button type="button" class="btn" data-link>${icon('link')}Link vehicle</button>`}`}
            <button type="button" class="btn btn-danger" data-remove>${icon('trash-2')}Remove</button>` : '';
        const position = d.latitude !== null && d.latitude !== undefined
            ? `${d.latitude.toFixed(5)}, ${d.longitude.toFixed(5)}` : null;

        container.innerHTML = `${pageHead({ subtitle: `${d.name} · ${d.uniqueId || 'no identifier'}` }, actions)}
          ${d.registrationStatus === 'PENDING' ? alertHtml('warning', `<strong>Not registered on the GPS server.</strong> ${esc(d.registrationError || '')}`) : ''}
          ${d.state === 'MISSING' ? alertHtml('error', '<strong>This device no longer exists on the GPS server.</strong> It may have been deleted there. Register it again, or remove it from FleetPro.') : ''}
          ${d.syncError ? alertHtml('warning', `Last sync problem: ${esc(d.syncError)}`) : ''}
          <div class="detail-grid">
            ${cardHtml({ title: 'Status', iconName: 'activity', body: `
              <div class="device-hero"><span class="type-card-icon">${icon(d.deviceType === 'TRACKER' || !d.deviceType ? 'cpu' : 'smartphone', { size: 26 })}</span>
                <div><h3>${esc(d.name)}</h3><div class="chips">${stateBadge(d)} ${typeHtml(d)}</div></div></div>
              ${dl([
                ['Connection', d.connection ? badge(d.connection.toUpperCase(), { text: label(d.connection) }) : '<span class="muted">Unknown</span>'],
                ['Last communication', timeCell(d.lastCommunication)],
                ['Last GPS update', `${timeCell(d.lastFixTime, { never: 'No GPS position yet' })}${d.positionStale && d.lastFixTime ? ' <span class="badge warning">Stale</span>' : ''}`],
                ['GPS accuracy', d.accuracy ? esc(accuracyText(d.accuracy)) : '<span class="muted">Not reported</span>'],
                ['Location', position ? `${esc(liveVehicle?.address || position)}${d.vehicle ? ` <a class="link" href="#/live?vehicle=${d.vehicle.id}">Show on map</a>` : ''}` : null],
                ['Registered on server', d.registeredAt ? esc(fmtDateTime(d.registeredAt)) : '<span class="muted">Not yet</span>'],
                ['Last synced', d.lastSyncedAt ? timeCell(d.lastSyncedAt) : null],
              ])}` })}
            ${cardHtml({ title: 'Hardware', iconName: 'cpu', body: dl([
                ['Type', typeHtml(d)],
                ['Identifier / IMEI', d.uniqueId ? `<code>${esc(d.uniqueId)}</code>` : null],
                ['Manufacturer', esc(d.manufacturer || '')],
                ['Model', esc(d.model || '')],
                ['Protocol', esc(d.protocol || '')],
                ['SIM number', esc(d.simNumber || '')],
                ['Installed', d.installationDate ? esc(fmtDate(d.installationDate)) : null],
                ['Description', esc(d.description || '')],
                ['GPS server ID', d.traccarDeviceId ? esc(String(d.traccarDeviceId)) : null],
              ]) })}
            ${cardHtml({ title: 'Vehicle', iconName: 'truck', body: `
              ${d.vehicle ? `<div class="entity"><span class="entity-icon">${icon('truck')}</span><div class="entity-text">
                  <span class="entity-title">${esc(d.vehicle.registrationNumber)}</span>${d.vehicle.name ? `<span class="entity-sub">${esc(d.vehicle.name)}</span>` : ''}</div></div>
                  ${canEdit ? `<div class="btn-row"><button type="button" class="btn btn-sm" data-link>${icon('refresh-cw')}Change vehicle</button>
                  <button type="button" class="btn btn-sm" data-unlink>${icon('unlink')}Unlink</button></div>` : ''}`
                : `<p class="muted">Not linked. Link it to a vehicle to show the vehicle on Live Tracking.</p>
                  ${canEdit && !discovered ? `<button type="button" class="btn btn-sm btn-primary" data-link>${icon('link')}Link vehicle</button>` : ''}`}
              <h4 class="dl-section">Link history</h4>
              ${assignments.length ? `<ul class="timeline">${assignments.map((a) => `<li><strong>${esc(a.registrationNumber)}</strong>
                  <span class="muted">${esc(fmtDateTime(a.assignedAt))} → ${a.unassignedAt ? esc(fmtDateTime(a.unassignedAt)) : 'now'}</span></li>`).join('')}</ul>`
                : '<p class="muted">Never linked to a vehicle.</p>'}` })}
            ${cardHtml({ title: 'Sensors', iconName: 'gauge', body: sensorsHtml(d, liveVehicle) })}
          </div>
          ${discovered ? '' : cardHtml({ title: 'Setup instructions', iconName: 'settings', subtitle: 'Values to enter on the device or in the Traccar Client app.',
            attrs: 'data-setup', body: guideHtml(guide) })}
          ${discovered ? '' : cardHtml({ title: 'Troubleshooting', iconName: 'shield-alert', subtitle: 'Live connection check with actionable advice.',
            actions: '<button type="button" class="btn btn-sm" data-check>' + icon('refresh-cw') + 'Run check</button>', attrs: 'data-trouble', body: loadingHtml('Checking the connection…') })}
          ${cardHtml({ title: 'History', iconName: 'history', body: history.length
            ? `<div class="table-wrap"><table class="data compact"><thead><tr><th>When</th><th>Event</th><th>Details</th><th class="hide-sm">By</th></tr></thead><tbody>
                ${history.map((h) => `<tr><td class="nowrap">${timeCell(h.at)}</td><td>${badge(h.success ? 'OK' : 'FAILED', { tone: h.success ? 'success' : 'error', text: EVENT_LABELS[h.type] || label(h.type) })}</td>
                  <td>${esc(h.message || '')}</td><td class="hide-sm">${esc(h.actor || 'System')}</td></tr>`).join('')}</tbody></table></div>`
            : '<p class="muted">No events yet.</p>' })}`;

        if (!discovered) runCheck();
    }

    async function runCheck(button) {
        const card = $('[data-trouble] .card-body', container);
        if (!card) return;
        const work = async () => {
            try {
                const check = await api(`/api/gps-devices/${id}/connection`);
                if (destroyed) return;
                card.innerHTML = `${check.connected && !check.positionStale && check.latestPosition
                    ? alertHtml('success', 'The device is connected and sending valid GPS positions.') : ''}
                  ${stagesHtml(check)}${positionHtml(check)}${issuesHtml(check.issues)}
                  <p class="hint check-time">Checked ${esc(fmtDateTime(check.checkedAt))}.</p>`;
            } catch (err) {
                if (!destroyed) card.innerHTML = alertHtml('error', esc(err.message));
            }
        };
        if (button) await busy(button, work);
        else await work();
    }

    container.addEventListener('click', async (e) => {
        const b = e.target.closest('button');
        if (!b || !container.contains(b)) return;
        const detail = () => api(`/api/gps-devices/${id}`).then((r) => r.device);
        try {
            if (b.matches('[data-check]')) await runCheck(b);
            else if (b.matches('[data-edit]')) editDevice(await detail(), load);
            else if (b.matches('[data-link]')) linkVehicle(await detail(), load);
            else if (b.matches('[data-unlink]')) unlinkVehicle(await detail(), load);
            else if (b.matches('[data-import]')) importDevice(await detail(), load);
            else if (b.matches('[data-remove]')) removeDevice(await detail(), () => { window.location.hash = '#/gps-devices'; });
            else if (b.matches('[data-sync]')) {
                await busy(b, async () => {
                    const r = await api('/api/gps-devices/sync', { method: 'POST' });
                    toast(r.message, r.success ? 'success' : 'error');
                });
                load();
            } else if (b.matches('[data-retry-reg]')) {
                await busy(b, async () => {
                    const r = await api(`/api/gps-devices/${id}/register`, { method: 'POST' });
                    toast(r.registrationStatus === 'REGISTERED' ? 'Device registered on the GPS server' : (r.registrationError || 'Still not registered'),
                        r.registrationStatus === 'REGISTERED' ? 'success' : 'error');
                });
                load();
            }
        } catch (err) {
            toast(err.message, 'error');
        }
    });

    // Keep status fresh while the page is open (paused when the tab is hidden).
    const timer = setInterval(() => {
        if (!document.hidden && !document.querySelector('dialog[open]')) runCheck();
    }, 30000);

    await load();
    return () => {
        destroyed = true;
        clearInterval(timer);
    };
}

/** Only values the device actually reports; nothing is invented. */
function sensorsHtml(d, v) {
    if (!d.vehicle) return '<p class="muted">Sensor values are shown when the device is linked to a vehicle.</p>';
    if (!v || !v.lastUpdate) return '<p class="muted">No position received yet, so there are no sensor values.</p>';
    const rows = [
        ['Speed', v.speedKmh !== null && v.speedKmh !== undefined ? `${fmtNumber(v.speedKmh)} km/h` : null],
        ['Ignition', v.ignition === null || v.ignition === undefined ? undefined : (v.ignition ? badge('ON', { tone: 'success', text: 'On' }) : badge('OFF', { tone: 'neutral', text: 'Off' }))],
        ['Battery', v.batteryLevel === null || v.batteryLevel === undefined ? undefined : `${fmtNumber(v.batteryLevel)}%`],
        ['Battery voltage', v.batteryVoltage === null || v.batteryVoltage === undefined ? undefined : `${fmtNumber(v.batteryVoltage, 2)} V`],
        ['Vehicle status', badge(v.status)],
    ];
    const reported = rows.filter(([, val]) => val !== undefined);
    return `${dl(reported)}${v.ignition === null && v.batteryLevel === null && v.batteryVoltage === null
        ? '<p class="hint">This device does not report ignition or battery. Only values the device sends are shown.</p>' : ''}`;
}
