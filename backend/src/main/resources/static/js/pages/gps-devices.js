// GPS Devices: summary cards (quick filters), searchable / sortable / paged table, connect wizard entry,
// sync with the GPS server, import of devices found on the server, and bulk registration from CSV.
import { api, download } from '../api.js';
import { GPS } from '../config.js';
import { can, crudPage } from '../crud.js';
import {
    $, alertHtml, busy, closeModal, esc, icon, kpiHtml, openModal, setKpi, state, toast,
} from '../ui.js';
import { kpiRow, pageHead } from './common.js';
import {
    editDevice, importDevice, linkVehicle, loadCatalog, removeDevice, stateBadge, timeCell, typeHtml, unlinkVehicle, vehicleCell,
} from './gps-common.js';

const STATUS_FILTERS = [
    { value: 'CONNECTED', label: 'Connected' },
    { value: 'OFFLINE', label: 'Offline' },
    { value: 'PENDING', label: 'Pending / awaiting data' },
    { value: 'UNASSIGNED', label: 'Not linked to a vehicle' },
    { value: 'DISCOVERED', label: 'Found on GPS server' },
    { value: 'MISSING', label: 'Missing on GPS server' },
];

export async function render(container, { meta }) {
    const canEdit = can('GPS_MANAGE');
    const actions = canEdit ? `<button type="button" class="btn" data-bulk>${icon('file-up')}Bulk import (CSV)</button>
        <button type="button" class="btn" data-sync>${icon('refresh-cw')}Sync now</button>
        <a class="btn btn-primary" href="#/gps-connect">${icon('plus')}Connect device</a>` : '';
    const before = `${pageHead(meta, actions)}
      <div data-banners></div>
      ${kpiRow([
        kpiHtml({ label: 'Total devices', key: 'total', iconName: 'satellite', tone: 'info', button: true, loading: true }),
        kpiHtml({ label: 'Connected', key: 'connected', iconName: 'wifi', tone: 'success', button: true, loading: true }),
        kpiHtml({ label: 'Offline', key: 'offline', iconName: 'wifi-off', tone: 'error', button: true, loading: true }),
        kpiHtml({ label: 'Pending setup', key: 'pending', iconName: 'loader', tone: 'warning', button: true, loading: true }),
        kpiHtml({ label: 'Unassigned', key: 'unassigned', iconName: 'unlink', tone: 'neutral', button: true, loading: true }),
    ], 'data-kpis')}`;

    const table = crudPage(container, {
        endpoint: '/api/gps-devices',
        canEdit,
        singular: 'GPS device',
        plural: 'GPS devices',
        addLabel: 'Connect device',
        searchPlaceholder: 'Search name, IMEI / identifier, vehicle, model…',
        emptyIcon: 'satellite',
        defaultSort: 'name,asc',
        before,
        toPage: (r) => r.page,
        onData: renderSummary,
        onAdd: () => { window.location.hash = '#/gps-connect'; },
        onDelete: (d, reload) => removeDevice(d, reload),
        onEdit: (d, reload) => (d.state === 'DISCOVERED' ? importDevice(d, reload) : editDevice(d, reload)),
        rowLink: (d) => (d.state === 'DISCOVERED' ? null : `#/gps-device?id=${d.id}`),
        view: (d) => {
            if (d.state === 'DISCOVERED') importDevice(d, () => table.reload());
            else window.location.hash = `#/gps-device?id=${d.id}`;
        },
        filters: [
            { name: 'status', label: 'Status', options: STATUS_FILTERS },
            { name: 'type', label: 'Type', options: GPS.deviceTypes.map((t) => ({ value: t.value, label: t.label })) },
        ],
        columns: [
            { label: 'Device', sort: 'name', render: (d) => `<div class="entity"><span class="entity-icon">${icon(d.deviceType === 'TRACKER' || !d.deviceType ? 'cpu' : 'smartphone')}</span>
                <div class="entity-text"><span class="entity-title">${esc(d.name)}</span>${d.description ? `<span class="entity-sub">${esc(d.description)}</span>` : ''}</div></div>` },
            { label: 'Identifier / IMEI', sort: 'uniqueId', render: (d) => (d.uniqueId ? `<span class="mono">${esc(d.uniqueId)}</span>` : '<span class="muted">—</span>') },
            { label: 'Type', sort: 'type', render: typeHtml },
            { label: 'Manufacturer', sort: 'manufacturer', className: 'hide-md', render: (d) => esc(d.manufacturer || '—') },
            { label: 'Model', sort: 'model', className: 'hide-md', render: (d) => esc(d.model || '—') },
            { label: 'Vehicle', sort: 'vehicle', render: vehicleCell },
            { label: 'Status', sort: 'status', render: (d) => `${stateBadge(d)}${d.registrationError ? `<div class="entity-sub truncate text-error" title="${esc(d.registrationError)}">${esc(d.registrationError)}</div>` : ''}` },
            { label: 'Last communication', sort: 'lastCommunication', className: 'nowrap', render: (d) => timeCell(d.lastCommunication) },
            { label: 'Last GPS update', sort: 'lastFix', className: 'nowrap hide-sm', render: (d) => `${timeCell(d.lastFixTime, { never: 'No GPS yet' })}${d.positionStale && d.lastFixTime ? ' <span class="badge warning" title="The position is older than the stale limit">Stale</span>' : ''}` },
        ],
        rowActions: (d) => {
            if (d.state === 'DISCOVERED') return [{ label: 'Import', iconName: 'download', onClick: (item, reload) => importDevice(item, reload) }];
            const list = [];
            if (d.registrationStatus === 'PENDING') {
                list.push({ label: 'Retry', iconName: 'refresh-cw', onClick: (item, reload) => retry(item, reload) });
            }
            list.push(d.vehicle
                ? { label: 'Unlink', iconName: 'unlink', onClick: (item, reload) => unlinkVehicle(item, reload) }
                : { label: 'Link', iconName: 'link', onClick: (item, reload) => linkVehicle(item, reload) });
            return list;
        },
    });

    function renderSummary(r) {
        const s = r.summary;
        const kpis = $('[data-kpis]', container);
        setKpi(kpis, 'total', String(s.total), s.discovered ? `${s.discovered} more found on GPS server` : 'Managed in FleetPro');
        setKpi(kpis, 'connected', String(s.connected), 'Sending data now');
        setKpi(kpis, 'offline', String(s.offline), s.missing ? `${s.missing} missing on GPS server` : 'Not communicating');
        setKpi(kpis, 'pending', String(s.pending), 'Waiting for registration or first data');
        setKpi(kpis, 'unassigned', String(s.unassigned), 'Not linked to a vehicle');
        const banners = [];
        if (r.gpsServerProblem) {
            banners.push(alertHtml('error', `<strong>GPS server problem.</strong> ${esc(r.gpsServerProblem)}
                ${state.user.admin ? ' <a class="link" href="#/settings">Open GPS settings</a>' : ' Ask an administrator to check the GPS settings.'}
                Device status below may be out of date.`));
        }
        if (s.discovered && canEdit) {
            banners.push(alertHtml('info', `<strong>${s.discovered} device${s.discovered === 1 ? '' : 's'} found on the GPS server</strong> that ${s.discovered === 1 ? 'is' : 'are'} not managed in FleetPro yet.
                <span class="alert-actions"><button type="button" class="btn btn-sm" data-show-discovered>Review</button>
                <button type="button" class="btn btn-sm btn-primary" data-import-all>${icon('download')}Import all</button></span>`));
        }
        $('[data-banners]', container).innerHTML = banners.join('');
    }

    async function retry(d, reload) {
        try {
            const result = await api(`/api/gps-devices/${d.id}/register`, { method: 'POST' });
            if (result.registrationStatus === 'REGISTERED') toast('Device registered on the GPS server', 'success');
            else toast(result.registrationError || 'Registration is still pending', 'error');
        } catch (err) {
            toast(err.message, 'error');
        }
        reload();
    }

    const kpiFilter = { total: '', connected: 'CONNECTED', offline: 'OFFLINE', pending: 'PENDING', unassigned: 'UNASSIGNED' };
    container.addEventListener('click', async (e) => {
        const kpi = e.target.closest('[data-kpi]');
        if (kpi && kpiFilter[kpi.dataset.kpi] !== undefined) {
            table.setFilters({ status: kpiFilter[kpi.dataset.kpi] });
            return;
        }
        if (e.target.closest('[data-show-discovered]')) {
            table.setFilters({ status: 'DISCOVERED' });
            return;
        }
        const importAll = e.target.closest('[data-import-all]');
        if (importAll) {
            busy(importAll, async () => {
                try {
                    const r = await api('/api/gps-devices/import-discovered', { method: 'POST' });
                    toast(`${r.imported} device${r.imported === 1 ? '' : 's'} imported. Link them to vehicles to show them on the map.`, 'success');
                    table.reload();
                } catch (err) {
                    toast(err.message, 'error');
                }
            });
            return;
        }
        const sync = e.target.closest('[data-sync]');
        if (sync) {
            busy(sync, async () => {
                try {
                    const r = await api('/api/gps-devices/sync', { method: 'POST' });
                    toast(r.message, r.success ? 'success' : 'error');
                } catch (err) {
                    toast(err.message, 'error');
                }
                table.reload();
            });
            return;
        }
        if (e.target.closest('[data-bulk]')) bulkDialog(() => table.reload());
    });

    // Capability check: tell managers early when devices cannot be registered automatically.
    if (canEdit) {
        loadCatalog({ fresh: true }).then((catalog) => {
            const c = catalog.capability;
            if (c.configured && c.canManageDevices === false) {
                $('[data-banners]', container).insertAdjacentHTML('afterbegin', alertHtml('warning', `<strong>Devices cannot be registered automatically.</strong> ${esc(c.message || '')}`));
            } else if (!c.configured) {
                $('[data-banners]', container).insertAdjacentHTML('afterbegin', alertHtml('info', `The GPS server is not connected yet, so devices are saved in FleetPro and registered once it is.
                    ${state.user.admin ? '<a class="link" href="#/settings">Connect the GPS server</a>' : 'Ask an administrator to connect it in Settings.'}`));
            }
        }).catch(() => { /* the list shows server problems itself */ });
    }

    // Status changes on the server side: refresh while the page is open and visible.
    const timer = setInterval(() => {
        if (!document.hidden && !document.querySelector('dialog[open]')) table.reload();
    }, 60000);

    return () => {
        clearInterval(timer);
        table.destroy();
    };
}

function bulkDialog(onDone) {
    const body = openModal('Bulk import GPS devices', `<form data-bulk-form novalidate>
        <p class="form-intro">Register many devices at once from a CSV file (up to 200 rows). Columns:
          <code>name, identifier, type, manufacturer, model, protocol, sim_number, vehicle_registration, installation_date, description</code>.
          Type is <code>tracker</code>, <code>android</code> or <code>iphone</code>. Vehicles are matched by registration number.</p>
        <div class="form-grid">
          <label class="full"><span class="label">CSV file</span><input type="file" name="file" accept=".csv,text/csv"></label>
          <label class="full"><span class="label">Or paste CSV</span><textarea name="csv" rows="6" spellcheck="false" placeholder="name,identifier,type,..."></textarea></label>
        </div>
        <div data-result></div>
        <div class="form-actions">
          <button type="button" class="btn btn-ghost" data-template>${icon('download')}Download template</button>
          <span class="grow"></span>
          <button type="button" class="btn" data-validate>${icon('list-checks')}Check file</button>
          <button type="submit" class="btn btn-primary">${icon('upload')}Import devices</button>
        </div>
      </form>`, { size: 'lg' });
    const form = $('[data-bulk-form]', body);
    const result = $('[data-result]', form);
    $('[data-template]', form).addEventListener('click', () => download('/api/gps-devices/bulk/template'));
    form.file.addEventListener('change', async () => {
        const file = form.file.files[0];
        if (!file) return;
        if (file.size > 200000) {
            result.innerHTML = alertHtml('error', 'The file is larger than 200 KB. Split it into smaller files.');
            return;
        }
        form.csv.value = await file.text();
    });
    const run = (validateOnly, button) => busy(button, async () => {
        const csv = form.csv.value.trim();
        if (!csv) {
            result.innerHTML = alertHtml('error', 'Choose a CSV file or paste the rows first.');
            return;
        }
        try {
            const r = await api('/api/gps-devices/bulk', { method: 'POST', body: { csv, validateOnly } });
            result.innerHTML = bulkResultHtml(r);
            if (!validateOnly && r.created) {
                toast(`${r.created} device${r.created === 1 ? '' : 's'} added`, 'success');
                onDone();
            }
        } catch (err) {
            result.innerHTML = alertHtml('error', esc(err.message));
        }
    });
    $('[data-validate]', form).addEventListener('click', (e) => run(true, e.currentTarget));
    form.addEventListener('submit', (e) => {
        e.preventDefault();
        run(false, form.querySelector('[type=submit]'));
    });
}

function bulkResultHtml(r) {
    const summary = r.validateOnly
        ? `${r.valid} of ${r.total} rows are valid${r.failed ? `, ${r.failed} need fixing` : ''}. Nothing has been saved yet.`
        : `${r.created} added, ${r.failed} not added, of ${r.total} rows.`;
    const tone = r.failed ? (r.created || r.valid ? 'warning' : 'error') : 'success';
    return `${alertHtml(tone, esc(summary))}
      <div class="table-wrap bulk-result"><table class="data compact">
        <thead><tr><th>Row</th><th>Name</th><th>Identifier</th><th>Result</th></tr></thead>
        <tbody>${r.rows.map((row) => `<tr><td>${row.row}</td><td>${esc(row.name || '—')}</td><td class="mono">${esc(row.uniqueId || '—')}</td>
          <td><span class="badge ${row.status === 'ERROR' ? 'error' : row.status === 'SAVED_NOT_REGISTERED' ? 'warning' : 'success'}">${esc(row.status.replaceAll('_', ' ').toLowerCase())}</span>
          ${row.message ? `<div class="entity-sub">${esc(row.message)}</div>` : ''}</td></tr>`).join('')}</tbody>
      </table></div>
      ${r.validateOnly ? '' : `<div class="form-actions"><button type="button" class="btn" data-done>Close</button></div>`}`;
}

// Close button inside the results (delegated, since results are re-rendered).
document.addEventListener('click', (e) => {
    if (e.target.closest('[data-bulk-form] [data-done]')) closeModal();
});
