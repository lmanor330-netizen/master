// Geofences: circles and polygons drawn on the map, with category, vehicles and entry / exit alerts. Entry and
// exit are detected by FleetPro from the real positions the GPS server reports (see Alerts).
import { api } from '../api.js';
import { can, emptyRefs, lookups } from '../crud.js';
import { createBaseMap } from '../map.js';
import {
    $, $$, alertHtml, badge, busy, cardHtml, confirmDialog, emptyHtml, errorHtml, esc, fmtNumber, icon, loadingHtml, toast,
} from '../ui.js';
import { pageHead } from './common.js';

const CATEGORIES = [
    { value: 'WAREHOUSE', label: 'Warehouse', tone: 'info' },
    { value: 'CUSTOMER', label: 'Customer site', tone: 'success' },
    { value: 'PARKING', label: 'Parking', tone: 'warning' },
    { value: 'RESTRICTED', label: 'Restricted area', tone: 'error' },
    { value: 'OTHER', label: 'Other', tone: 'violet' },
];
const categoryLabel = (c) => CATEGORIES.find((x) => x.value === c)?.label || c;
const categoryBadge = (c) => badge(c, { tone: CATEGORIES.find((x) => x.value === c)?.tone || '', text: categoryLabel(c) });

export async function render(container, { meta, params }) {
    const editable = can('GPS_MANAGE');
    container.innerHTML = `${pageHead(meta, `<a class="btn" href="#/alerts?type=GEOFENCE_ENTER">${icon('bell-ring')}Geofence alerts</a>
        ${editable ? `<button class="btn btn-primary" type="button" data-add>${icon('plus')}Add geofence</button>` : ''}`)}
      <div class="geofence-grid">
        <section class="card geofence-map-card"><div class="geofence-map" data-map role="region" aria-label="Geofence map"></div>
          <div class="map-legend geofence-legend">${CATEGORIES.map((c) => `<span><i class="gf-dot gf-${c.value.toLowerCase()}"></i>${esc(c.label)}</span>`).join('')}</div></section>
        <aside class="card geofence-side" data-side>${loadingHtml()}</aside>
      </div>`;

    const map = createBaseMap($('[data-map]', container));
    const fenceLayer = map ? L.featureGroup().addTo(map) : null;
    const draftLayer = map ? L.layerGroup().addTo(map) : null;
    const vehicleLayer = map ? L.layerGroup().addTo(map) : null;
    let fences = [];
    let refs = emptyRefs;
    let editing = null; // { id, shape, center, radius, corners }
    let alive = true;
    const layers = new Map();

    function shapeLayer(g, extra = {}) {
        const cls = `gf gf-${g.category.toLowerCase()}${g.active ? '' : ' gf-inactive'}`;
        if (g.shape === 'CIRCLE') return L.circle([g.centerLatitude, g.centerLongitude], { radius: g.radiusMeters, className: cls, ...extra });
        return L.polygon(g.polygon, { className: cls, ...extra });
    }

    function drawFences() {
        if (!map) return;
        fenceLayer.clearLayers();
        layers.clear();
        for (const g of fences) {
            if (editing && editing.id === g.id) continue;
            const layer = shapeLayer(g).bindTooltip(esc(g.name), { sticky: true }).addTo(fenceLayer);
            layer.on('click', () => focus(g.id));
            layers.set(g.id, layer);
        }
    }

    function fitAll() {
        if (map && fenceLayer.getLayers().length) map.fitBounds(fenceLayer.getBounds(), { padding: [32, 32], maxZoom: 15 });
    }

    function focus(id) {
        const layer = layers.get(id);
        if (layer && map) map.fitBounds(layer.getBounds(), { padding: [48, 48], maxZoom: 17 });
        $$('[data-fence]', container).forEach((el) => el.classList.toggle('is-selected', Number(el.dataset.fence) === id));
    }

    async function loadVehicles() {
        if (!map) return;
        try {
            const snapshot = await api('/api/live');
            if (!alive || snapshot.source !== 'LIVE') return;
            vehicleLayer.clearLayers();
            snapshot.vehicles.filter((v) => v.latitude !== null && v.latitude !== undefined).forEach((v) => {
                L.circleMarker([v.latitude, v.longitude], { radius: 5, className: 'gf-vehicle', weight: 2 })
                    .bindTooltip(esc(v.registrationNumber || v.name || 'Vehicle')).addTo(vehicleLayer);
            });
        } catch {
            // vehicles on the map are a convenience only
        }
    }

    function listHtml() {
        if (!fences.length) {
            return `<div class="card-body">${emptyHtml(editable ? 'Draw a circle or polygon around a warehouse, customer site, parking area or restricted area to get entry and exit alerts.' : 'No geofences have been set up yet.', {
                title: 'No geofences yet', iconName: 'hexagon',
                action: editable ? `<button class="btn btn-primary" type="button" data-add>${icon('plus')}Add geofence</button>` : '',
            })}</div>`;
        }
        return `<div class="card-header"><div><h2 class="card-title">${icon('hexagon')}Geofences</h2><p class="card-subtitle">${fmtNumber(fences.length)} defined</p></div></div>
          <ul class="geofence-list">${fences.map((g) => `<li class="geofence-item" data-fence="${g.id}">
            <button class="geofence-main" type="button" data-focus="${g.id}">
              <span class="geofence-name">${esc(g.name)}${g.active ? '' : ' <span class="badge">Paused</span>'}</span>
              <span class="geofence-meta">${categoryBadge(g.category)}
                <span class="muted small">${g.shape === 'CIRCLE' ? `Circle · ${fmtNumber(g.radiusMeters)} m` : `Polygon · ${g.polygon.length} corners`}</span></span>
              <span class="muted small">${g.allVehicles ? 'All vehicles' : `${g.vehicles.length} vehicle${g.vehicles.length === 1 ? '' : 's'}: ${esc(g.vehicles.slice(0, 3).map((v) => v.registrationNumber).join(', '))}${g.vehicles.length > 3 ? '…' : ''}`}
                · Alerts: ${[g.alertOnEnter && 'entry', g.alertOnExit && 'exit'].filter(Boolean).join(' and ') || 'off'}</span>
            </button>
            ${editable ? `<span class="row-actions"><button class="btn btn-sm btn-icon" type="button" data-edit="${g.id}" title="Edit" aria-label="Edit ${esc(g.name)}">${icon('pencil')}</button>
              <button class="btn btn-sm btn-icon" type="button" data-delete="${g.id}" title="Delete" aria-label="Delete ${esc(g.name)}">${icon('trash-2')}</button></span>` : ''}
          </li>`).join('')}</ul>`;
    }

    function showList() {
        editing = null;
        draftLayer?.clearLayers();
        map?.getContainer().classList.remove('is-editing');
        const side = $('[data-side]', container);
        side.innerHTML = listHtml();
        drawFences();
        $$('[data-focus]', side).forEach((b) => b.addEventListener('click', () => focus(Number(b.dataset.focus))));
        $$('[data-edit]', side).forEach((b) => b.addEventListener('click', () => edit(fences.find((g) => g.id === Number(b.dataset.edit)))));
        $$('[data-delete]', side).forEach((b) => b.addEventListener('click', () => remove(fences.find((g) => g.id === Number(b.dataset.delete)))));
        $$('[data-add]', container).forEach((b) => { b.onclick = () => edit(null); });
    }

    async function remove(g) {
        const ok = await confirmDialog(`Delete the geofence “${g.name}”? Its past alerts stay in the alert history.`, 'Delete geofence');
        if (!ok) return;
        try {
            await api(`/api/geofences/${g.id}`, { method: 'DELETE' });
            toast('Geofence deleted', 'success');
            await load();
        } catch (err) {
            toast(err.message, 'error');
        }
    }

    function drawDraft() {
        if (!map || !editing) return;
        draftLayer.clearLayers();
        const form = $('[data-editor]', container);
        const category = form?.elements.category.value || 'OTHER';
        const cls = `gf gf-${category.toLowerCase()} gf-draft`;
        if (editing.shape === 'CIRCLE' && editing.center) {
            L.circle(editing.center, { radius: editing.radius || 200, className: cls }).addTo(draftLayer);
            L.circleMarker(editing.center, { radius: 4, className: 'gf-corner' }).addTo(draftLayer);
        }
        if (editing.shape === 'POLYGON' && editing.corners.length) {
            if (editing.corners.length >= 3) L.polygon(editing.corners, { className: cls }).addTo(draftLayer);
            else L.polyline(editing.corners, { className: cls }).addTo(draftLayer);
            editing.corners.forEach((c) => L.circleMarker(c, { radius: 4, className: 'gf-corner' }).addTo(draftLayer));
        }
        const hint = $('[data-hint]', container);
        if (hint) {
            hint.textContent = editing.shape === 'CIRCLE'
                ? (editing.center ? 'Click the map again to move the centre.' : 'Click the map to place the centre of the circle.')
                : `${editing.corners.length} corner${editing.corners.length === 1 ? '' : 's'} placed. Click the map to add corners (at least 3).`;
        }
    }

    function edit(g) {
        editing = g
            ? { id: g.id, shape: g.shape, center: g.shape === 'CIRCLE' ? [g.centerLatitude, g.centerLongitude] : null, radius: g.radiusMeters || 200, corners: g.shape === 'POLYGON' ? g.polygon.map((p) => [p[0], p[1]]) : [] }
            : { id: null, shape: 'CIRCLE', center: null, radius: 200, corners: [] };
        drawFences();
        map?.getContainer().classList.add('is-editing');
        const v = g || { name: '', category: 'WAREHOUSE', description: '', alertOnEnter: true, alertOnExit: true, allVehicles: true, active: true, vehicles: [] };
        const chosen = new Set(v.vehicles.map((x) => x.id));
        const side = $('[data-side]', container);
        side.innerHTML = `<div class="card-header"><h2 class="card-title">${icon(g ? 'pencil' : 'plus')}${g ? 'Edit geofence' : 'New geofence'}</h2></div>
          <form class="card-body geofence-editor" data-editor novalidate>
            <label class="field"><span class="label">Name *</span><input class="input" name="name" required maxlength="120" value="${esc(v.name)}"></label>
            <label class="field"><span class="label">Category</span><select class="select" name="category">${CATEGORIES.map((c) => `<option value="${c.value}"${c.value === v.category ? ' selected' : ''}>${esc(c.label)}</option>`).join('')}</select></label>
            <fieldset class="field"><legend class="label">Shape</legend><div class="segmented">
              <label><input type="radio" name="shape" value="CIRCLE"${editing.shape === 'CIRCLE' ? ' checked' : ''}> Circle</label>
              <label><input type="radio" name="shape" value="POLYGON"${editing.shape === 'POLYGON' ? ' checked' : ''}> Polygon</label></div></fieldset>
            <p class="hint" data-hint role="status"></p>
            <div data-circle>
              <div class="form-row"><label class="field"><span class="label">Centre latitude</span><input class="input" name="lat" type="number" step="any" min="-90" max="90" value="${editing.center ? editing.center[0] : ''}"></label>
                <label class="field"><span class="label">Centre longitude</span><input class="input" name="lon" type="number" step="any" min="-180" max="180" value="${editing.center ? editing.center[1] : ''}"></label></div>
              <label class="field"><span class="label">Radius (metres)</span><input class="input" name="radius" type="number" min="20" max="100000" step="10" value="${editing.radius}"></label>
            </div>
            <div data-polygon class="btn-group"><button class="btn btn-sm" type="button" data-undo>${icon('undo-2')}Undo last corner</button><button class="btn btn-sm" type="button" data-clear>Clear corners</button></div>
            <label class="field"><span class="label">Description</span><input class="input" name="description" maxlength="500" value="${esc(v.description || '')}"></label>
            <fieldset class="field"><legend class="label">Alerts</legend>
              <label class="check"><input type="checkbox" name="alertOnEnter"${v.alertOnEnter ? ' checked' : ''}> When a vehicle enters</label>
              <label class="check"><input type="checkbox" name="alertOnExit"${v.alertOnExit ? ' checked' : ''}> When a vehicle leaves</label>
              <label class="check"><input type="checkbox" name="active"${v.active ? ' checked' : ''}> Active (watch this geofence)</label></fieldset>
            <fieldset class="field"><legend class="label">Vehicles</legend>
              <label class="check"><input type="checkbox" name="allVehicles"${v.allVehicles ? ' checked' : ''}> All vehicles</label>
              <div class="check-list" data-vehicles${v.allVehicles ? ' hidden' : ''}>${refs.vehicles.length ? refs.vehicles.map((x) => `<label class="check"><input type="checkbox" name="vehicle" value="${x.id}"${chosen.has(x.id) ? ' checked' : ''}> ${esc(x.registrationNumber)}</label>`).join('') : '<p class="muted small">No vehicles yet.</p>'}</div></fieldset>
            <div data-error></div>
            <div class="form-actions"><button class="btn" type="button" data-cancel>Cancel</button><button class="btn btn-primary" type="submit">Save geofence</button></div>
          </form>`;
        const form = $('[data-editor]', side);
        const sync = () => {
            $('[data-circle]', form).hidden = editing.shape !== 'CIRCLE';
            $('[data-polygon]', form).hidden = editing.shape !== 'POLYGON';
            drawDraft();
        };
        $$('input[name=shape]', form).forEach((r) => r.addEventListener('change', () => {
            editing.shape = r.value;
            sync();
        }));
        form.elements.category.addEventListener('change', drawDraft);
        form.elements.radius.addEventListener('input', () => {
            editing.radius = Number(form.elements.radius.value) || 0;
            drawDraft();
        });
        const typedCentre = () => {
            const lat = Number(form.elements.lat.value);
            const lon = Number(form.elements.lon.value);
            if (form.elements.lat.value !== '' && form.elements.lon.value !== '' && Math.abs(lat) <= 90 && Math.abs(lon) <= 180) {
                editing.center = [lat, lon];
                drawDraft();
                map?.setView(editing.center, Math.max(map.getZoom(), 14));
            }
        };
        form.elements.lat.addEventListener('change', typedCentre);
        form.elements.lon.addEventListener('change', typedCentre);
        $('[data-undo]', form).addEventListener('click', () => {
            editing.corners.pop();
            drawDraft();
        });
        $('[data-clear]', form).addEventListener('click', () => {
            editing.corners = [];
            drawDraft();
        });
        form.elements.allVehicles.addEventListener('change', () => { $('[data-vehicles]', form).hidden = form.elements.allVehicles.checked; });
        $('[data-cancel]', form).addEventListener('click', showList);
        form.addEventListener('submit', async (e) => {
            e.preventDefault();
            const errorBox = $('[data-error]', form);
            errorBox.innerHTML = '';
            const vehicleIds = $$('input[name=vehicle]:checked', form).map((x) => Number(x.value));
            const body = {
                name: form.elements.name.value.trim(),
                category: form.elements.category.value,
                shape: editing.shape,
                description: form.elements.description.value.trim() || null,
                alertOnEnter: form.elements.alertOnEnter.checked,
                alertOnExit: form.elements.alertOnExit.checked,
                active: form.elements.active.checked,
                allVehicles: form.elements.allVehicles.checked,
                vehicleIds: form.elements.allVehicles.checked ? [] : vehicleIds,
            };
            if (!body.name) {
                errorBox.innerHTML = alertHtml('error', 'Enter a name.');
                return;
            }
            if (editing.shape === 'CIRCLE') {
                if (!editing.center) {
                    errorBox.innerHTML = alertHtml('error', 'Click the map (or type the latitude and longitude) to place the centre.');
                    return;
                }
                Object.assign(body, { centerLatitude: editing.center[0], centerLongitude: editing.center[1], radiusMeters: Number(form.elements.radius.value) });
            } else {
                if (editing.corners.length < 3) {
                    errorBox.innerHTML = alertHtml('error', 'Click the map to place at least 3 corners.');
                    return;
                }
                body.polygon = editing.corners;
            }
            await busy(form.querySelector('button[type=submit]'), async () => {
                try {
                    await api(editing.id ? `/api/geofences/${editing.id}` : '/api/geofences', { method: editing.id ? 'PUT' : 'POST', body });
                    toast(editing.id ? 'Geofence saved' : 'Geofence created', 'success');
                    await load();
                } catch (err) {
                    errorBox.innerHTML = alertHtml('error', esc(err.message));
                }
            });
        });
        sync();
        form.elements.name.focus();
        if (editing.center) map?.setView(editing.center, 15);
        else if (editing.corners.length) map?.fitBounds(L.latLngBounds(editing.corners), { padding: [48, 48] });
    }

    map?.on('click', (e) => {
        if (!editing) return;
        const point = [Number(e.latlng.lat.toFixed(6)), Number(e.latlng.lng.toFixed(6))];
        const form = $('[data-editor]', container);
        if (editing.shape === 'CIRCLE') {
            editing.center = point;
            if (form) {
                form.elements.lat.value = point[0];
                form.elements.lon.value = point[1];
            }
        } else {
            editing.corners.push(point);
        }
        drawDraft();
    });

    async function load() {
        try {
            [fences, refs] = await Promise.all([api('/api/geofences'), lookups().catch(() => emptyRefs)]);
        } catch (err) {
            $('[data-side]', container).innerHTML = `<div class="card-body">${errorHtml(err.message)}</div>`;
            return;
        }
        if (!alive) return;
        showList();
        const wanted = Number(params.get('id'));
        if (wanted && layers.has(wanted)) focus(wanted);
        else fitAll();
    }

    await load();
    loadVehicles();
    return () => {
        alive = false;
        map?.remove();
    };
}

export { CATEGORIES, categoryLabel };
