// Route history and playback: the positions the GPS server stored for one vehicle in a period, with stops,
// ignition changes, a speed profile, a point table and CSV export. Nothing is interpolated or invented: playback
// steps from one stored point to the next.
import { api, download } from '../api.js';
import { emptyRefs, lookups } from '../crud.js';
import { createBaseMap, headingClass } from '../map.js';
import {
    $, $$, DASH, alertHtml, cardHtml, emptyHtml, errorHtml, esc, fmtDateTime, fmtKm, fmtNumber, icon, kpiHtml, loadingHtml,
    setKpi, toLocalInput,
} from '../ui.js';
import { kpiRow, pageHead } from './common.js';

const SPEEDS = [1, 2, 4, 8, 16];
const BASE_STEP_MS = 400;

const fmtSeconds = (s) => {
    if (s === null || s === undefined) return DASH;
    const m = Math.round(s / 60);
    if (m < 60) return `${m} min`;
    return `${Math.floor(m / 60)} h${m % 60 ? ` ${m % 60} min` : ''}`;
};
const fmtSpeed = (v) => (v === null || v === undefined ? DASH : `${fmtNumber(v)} km/h`);
const fmtTime = (iso) => (iso ? new Date(iso).toLocaleString('en-IN', { day: '2-digit', month: 'short', hour: '2-digit', minute: '2-digit', second: '2-digit' }) : DASH);
const ignitionText = (v) => (v === true ? 'On' : v === false ? 'Off' : 'Not reported');
const where = (p) => p.address || `${p.latitude.toFixed(5)}, ${p.longitude.toFixed(5)}`;

function defaultRange() {
    const end = new Date();
    const start = new Date(end);
    start.setHours(0, 0, 0, 0);
    return { from: toLocalInput(start.toISOString()), to: toLocalInput(end.toISOString()) };
}

export async function render(container, { meta, params }) {
    let refs;
    try {
        refs = await lookups();
    } catch {
        refs = emptyRefs;
    }
    const range = defaultRange();
    const fromParam = params.get('from') ? toLocalInput(params.get('from')) : range.from;
    const toParam = params.get('to') ? toLocalInput(params.get('to')) : range.to;
    const selected = params.get('vehicleId') || '';

    container.innerHTML = `${pageHead(meta, `<button class="btn" type="button" data-export disabled>${icon('download')}Export CSV</button>`)}
      <section class="card">
        <form class="toolbar" data-filters>
          <label class="field"><span>Vehicle</span><select class="select" name="vehicleId" required>
            <option value="">Choose a vehicle</option>
            ${refs.vehicleOptions.map((o) => `<option value="${esc(o.value)}"${String(o.value) === selected ? ' selected' : ''}>${esc(o.label)}</option>`).join('')}</select></label>
          <label class="field"><span>From</span><input class="input" type="datetime-local" name="from" value="${esc(fromParam)}" required></label>
          <label class="field"><span>To</span><input class="input" type="datetime-local" name="to" value="${esc(toParam)}" required></label>
          <label class="field"><span>Stops longer than</span><select class="select" name="minStopMinutes">
            ${[2, 5, 10, 15, 30, 60].map((m) => `<option value="${m}"${m === 5 ? ' selected' : ''}>${m} min</option>`).join('')}</select></label>
          <button class="btn btn-primary" type="submit">${icon('search')}Show route</button>
          <div class="btn-group" role="group" aria-label="Quick ranges">
            <button class="btn btn-sm" type="button" data-range="today">Today</button>
            <button class="btn btn-sm" type="button" data-range="yesterday">Yesterday</button>
            <button class="btn btn-sm" type="button" data-range="24h">Last 24 h</button>
          </div>
        </form>
      </section>
      <div data-notice></div>
      ${kpiRow([
        kpiHtml({ label: 'Distance', key: 'distance', iconName: 'route', tone: 'info', sub: 'Choose a vehicle and period' }),
        kpiHtml({ label: 'Driving time', key: 'moving', iconName: 'timer', tone: 'success' }),
        kpiHtml({ label: 'Stops', key: 'stops', iconName: 'octagon-alert', tone: 'warning' }),
        kpiHtml({ label: 'Top speed', key: 'max', iconName: 'gauge', tone: 'violet' }),
        kpiHtml({ label: 'GPS points', key: 'points', iconName: 'map-pin', tone: 'neutral' }),
      ], 'data-summary')}
      <div class="history-grid">
        <section class="card history-map-card">
          <div class="history-map" data-map role="region" aria-label="Route map"></div>
          <div class="playback" data-playback hidden>
            <button class="btn btn-icon" type="button" data-restart title="Back to start" aria-label="Back to start">${icon('skip-back')}</button>
            <button class="btn btn-primary btn-icon" type="button" data-play title="Play" aria-label="Play">${icon('play')}</button>
            <input type="range" class="playback-seek" data-seek min="0" max="0" value="0" aria-label="Position in route">
            <label class="playback-speed"><span class="sr-only">Playback speed</span><select class="select select-sm" data-speed>
              ${SPEEDS.map((s) => `<option value="${s}"${s === 4 ? ' selected' : ''}>${s}×</option>`).join('')}</select></label>
            <span class="muted small" data-step></span>
          </div>
        </section>
        <aside class="card history-side" data-current>
          ${emptyHtml('Choose a vehicle and period, then press Show route.', { title: 'No route loaded', iconName: 'history' })}
        </aside>
      </div>
      <div data-speed-card></div>
      <div class="detail-grid" data-lists></div>
      <div data-points></div>`;

    const form = $('[data-filters]', container);
    const kpis = $('[data-summary]', container);
    const map = createBaseMap($('[data-map]', container));
    const routeLayer = map ? L.layerGroup().addTo(map) : null;
    let alive = true;
    let data = null;
    let marker = null;
    let index = 0;
    let timer = null;
    let pointsPage = 0;

    function query() {
        const v = Object.fromEntries(new FormData(form).entries());
        return {
            vehicleId: v.vehicleId,
            from: new Date(v.from).toISOString(),
            to: new Date(v.to).toISOString(),
            minStopMinutes: v.minStopMinutes,
        };
    }

    function setRange(kind) {
        const now = new Date();
        let start;
        let end = now;
        if (kind === 'today') {
            start = new Date(now);
            start.setHours(0, 0, 0, 0);
        } else if (kind === 'yesterday') {
            end = new Date(now);
            end.setHours(0, 0, 0, 0);
            start = new Date(end.getTime() - 86400000);
        } else {
            start = new Date(now.getTime() - 86400000);
        }
        form.elements.from.value = toLocalInput(start.toISOString());
        form.elements.to.value = toLocalInput(end.toISOString());
        if (form.elements.vehicleId.value) load();
    }

    function stop() {
        clearInterval(timer);
        timer = null;
        const play = $('[data-play]', container);
        play.innerHTML = icon('play');
        play.title = 'Play';
        play.setAttribute('aria-label', 'Play');
    }

    function play() {
        if (!data?.points.length) return;
        if (index >= data.points.length - 1) index = 0;
        const play = $('[data-play]', container);
        play.innerHTML = icon('pause');
        play.title = 'Pause';
        play.setAttribute('aria-label', 'Pause');
        clearInterval(timer);
        timer = setInterval(() => {
            if (index >= data.points.length - 1) {
                stop();
                return;
            }
            show(index + 1, { follow: true });
        }, BASE_STEP_MS / Number($('[data-speed]', container).value));
    }

    function show(i, { follow = false } = {}) {
        if (!data?.points.length) return;
        index = Math.max(0, Math.min(data.points.length - 1, i));
        const p = data.points[index];
        $('[data-seek]', container).value = String(index);
        $('[data-step]', container).textContent = `Point ${fmtNumber(index + 1)} of ${fmtNumber(data.points.length)}`;
        if (map) {
            const html = `<div class="vmarker moving playback-marker"><span class="vmarker-heading ${headingClass(p.course || 0)}">${icon('navigation-2')}</span></div>`;
            const iconEl = L.divIcon({ className: 'vmarker-wrap', html, iconSize: [30, 30], iconAnchor: [15, 15] });
            if (!marker) marker = L.marker([p.latitude, p.longitude], { icon: iconEl, zIndexOffset: 1000, keyboard: false }).addTo(routeLayer);
            else marker.setLatLng([p.latitude, p.longitude]).setIcon(iconEl);
            if (follow && !map.getBounds().pad(-0.15).contains([p.latitude, p.longitude])) map.panTo([p.latitude, p.longitude]);
        }
        $('[data-current]', container).innerHTML = `<div class="card-header"><h2 class="card-title">${icon('map-pin')}At this point</h2></div>
          <div class="card-body"><dl class="kv">
            <dt>Time</dt><dd>${esc(fmtTime(p.time))}</dd>
            <dt>Speed</dt><dd>${esc(fmtSpeed(p.speedKmh))}</dd>
            <dt>Ignition</dt><dd>${esc(ignitionText(p.ignition))}</dd>
            <dt>Heading</dt><dd>${p.course === null || p.course === undefined ? DASH : `${fmtNumber(p.course)}°`}</dd>
            <dt>Accuracy</dt><dd>${p.accuracy ? `± ${fmtNumber(p.accuracy)} m` : 'Not reported'}</dd>
            <dt>Location</dt><dd>${esc(where(p))}</dd>
          </dl>
          <p class="muted small">Playback moves from one stored GPS point to the next; nothing between points is estimated.</p></div>`;
        drawSpeedCursor();
    }

    function drawRoute() {
        if (!map) return;
        routeLayer.clearLayers();
        marker = null;
        const pts = data.points;
        if (!pts.length) return;
        const line = L.polyline(pts.map((p) => [p.latitude, p.longitude]), { className: 'route-line', weight: 4, opacity: 0.9 }).addTo(routeLayer);
        const pin = (cls, html, title) => L.divIcon({ className: 'route-pin-wrap', html: `<div class="route-pin ${cls}" title="${esc(title)}">${html}</div>`, iconSize: [26, 26], iconAnchor: [13, 13] });
        L.marker([data.start.latitude, data.start.longitude], { icon: pin('start', icon('flag', { size: 14 }), 'Start') })
            .bindPopup(`<strong>Start</strong><br>${esc(fmtTime(data.start.time))}`).addTo(routeLayer);
        L.marker([data.end.latitude, data.end.longitude], { icon: pin('end', icon('flag', { size: 14 }), 'End') })
            .bindPopup(`<strong>End</strong><br>${esc(fmtTime(data.end.time))}`).addTo(routeLayer);
        data.stops.forEach((s, n) => {
            L.marker([s.latitude, s.longitude], { icon: pin('stop', String(n + 1), `Stop ${n + 1}`) })
                .bindPopup(`<strong>Stop ${n + 1}</strong> · ${esc(fmtSeconds(s.durationSeconds))}<br>${esc(fmtTime(s.start))} – ${esc(fmtTime(s.end))}<br>Ignition: ${esc(ignitionText(s.ignition))}`)
                .addTo(routeLayer);
        });
        data.ignitionEvents.forEach((e) => {
            L.circleMarker([e.latitude, e.longitude], { radius: 5, className: e.on ? 'ign-on' : 'ign-off', weight: 2 })
                .bindPopup(`Ignition ${e.on ? 'on' : 'off'}<br>${esc(fmtTime(e.time))}`).addTo(routeLayer);
        });
        map.fitBounds(line.getBounds(), { padding: [32, 32], maxZoom: 16 });
    }

    let speedSvg = null;
    function drawSpeed() {
        const holder = $('[data-speed-card]', container);
        const pts = data.points;
        const speeds = pts.map((p) => p.speedKmh);
        if (!pts.length || speeds.every((s) => s === null || s === undefined)) {
            holder.innerHTML = '';
            speedSvg = null;
            return;
        }
        const max = Math.max(10, ...speeds.filter((s) => s !== null && s !== undefined));
        const t0 = new Date(pts[0].time).getTime();
        const span = Math.max(1, new Date(pts[pts.length - 1].time).getTime() - t0);
        const x = (p) => ((new Date(p.time).getTime() - t0) / span) * 1000;
        const y = (s) => 110 - ((s || 0) / max) * 100;
        const d = pts.map((p, i) => `${i ? 'L' : 'M'}${x(p).toFixed(1)},${y(p.speedKmh).toFixed(1)}`).join('');
        holder.innerHTML = cardHtml({
            title: 'Speed', iconName: 'gauge', subtitle: `Top ${fmtSpeed(data.summary.maxSpeedKmh)} · click the chart to jump to that moment`,
            body: `<svg class="speed-profile" viewBox="0 0 1000 120" preserveAspectRatio="none" role="img" aria-label="Speed over time" data-speed-svg>
                <path class="area" d="${d}L1000,110L0,110Z"/><path class="line" d="${d}"/><line class="cursor" x1="0" x2="0" y1="0" y2="120" data-cursor/></svg>
              <div class="speed-axis muted small"><span>${esc(fmtTime(pts[0].time))}</span><span>${fmtNumber(max)} km/h max scale</span><span>${esc(fmtTime(pts[pts.length - 1].time))}</span></div>`,
        });
        speedSvg = $('[data-speed-svg]', holder);
        speedSvg.addEventListener('click', (e) => {
            const rect = speedSvg.getBoundingClientRect();
            const target = t0 + ((e.clientX - rect.left) / rect.width) * span;
            let best = 0;
            pts.forEach((p, i) => {
                if (Math.abs(new Date(p.time).getTime() - target) < Math.abs(new Date(pts[best].time).getTime() - target)) best = i;
            });
            stop();
            show(best);
            map?.panTo([pts[best].latitude, pts[best].longitude]);
        });
        drawSpeedCursor();
    }

    function drawSpeedCursor() {
        if (!speedSvg || !data?.points.length) return;
        const pts = data.points;
        const t0 = new Date(pts[0].time).getTime();
        const span = Math.max(1, new Date(pts[pts.length - 1].time).getTime() - t0);
        const xx = ((new Date(pts[index].time).getTime() - t0) / span) * 1000;
        const c = $('[data-cursor]', speedSvg);
        c.setAttribute('x1', xx);
        c.setAttribute('x2', xx);
    }

    function drawLists() {
        const stops = data.stops;
        $('[data-lists]', container).innerHTML = cardHtml({
            title: 'Stops', iconName: 'octagon-alert', subtitle: `Stopped for at least ${data.minStopMinutes} min`, bodyClass: 'flush',
            body: stops.length ? `<div class="table-wrap"><table class="data"><thead><tr><th>#</th><th>From</th><th>To</th><th class="num">Duration</th><th>Ignition</th><th>Location</th></tr></thead>
              <tbody>${stops.map((s, n) => `<tr class="is-clickable" data-stop="${n}"><td>${n + 1}</td><td>${esc(fmtTime(s.start))}</td><td>${esc(fmtTime(s.end))}</td>
                <td class="num">${esc(fmtSeconds(s.durationSeconds))}</td><td>${esc(ignitionText(s.ignition))}</td><td>${esc(s.address || `${s.latitude.toFixed(5)}, ${s.longitude.toFixed(5)}`)}</td></tr>`).join('')}</tbody></table></div>`
                : emptyHtml('No stops of this length in the period.', { iconName: 'octagon-alert' }),
        }) + cardHtml({
            title: 'Ignition', iconName: 'key', subtitle: 'Changes reported by the device', bodyClass: 'flush',
            body: data.ignitionEvents.length ? `<div class="table-wrap"><table class="data"><thead><tr><th>Time</th><th>Ignition</th></tr></thead>
              <tbody>${data.ignitionEvents.map((e) => `<tr><td>${esc(fmtTime(e.time))}</td><td>${e.on ? '<span class="badge success">On</span>' : '<span class="badge">Off</span>'}</td></tr>`).join('')}</tbody></table></div>`
                : emptyHtml('No ignition changes reported. Phones and many basic trackers do not report ignition.', { iconName: 'key' }),
        });
        $$('[data-stop]', container).forEach((row) => row.addEventListener('click', () => {
            const s = data.stops[Number(row.dataset.stop)];
            map?.setView([s.latitude, s.longitude], 16);
        }));
    }

    async function loadPoints() {
        const holder = $('[data-points]', container);
        holder.innerHTML = cardHtml({ title: 'All GPS points', iconName: 'list', body: loadingHtml() });
        try {
            const page = await api('/api/history/points', { query: { ...query(), page: pointsPage, size: 50 } });
            if (!alive) return;
            const pages = Math.max(1, Math.ceil(page.total / page.size));
            holder.innerHTML = cardHtml({
                title: 'All GPS points', iconName: 'list', subtitle: `${fmtNumber(page.total)} stored points, every one listed (the map may show fewer)`, bodyClass: 'flush',
                body: `<div class="table-wrap"><table class="data"><thead><tr><th>Time</th><th class="num">Speed</th><th>Ignition</th><th class="num">Accuracy</th><th>Location</th></tr></thead>
                  <tbody>${page.items.map((p) => `<tr><td>${esc(fmtTime(p.time))}</td><td class="num">${esc(fmtSpeed(p.speedKmh))}</td><td>${esc(ignitionText(p.ignition))}</td>
                    <td class="num">${p.accuracy ? `${fmtNumber(p.accuracy)} m` : DASH}</td><td>${esc(where(p))}</td></tr>`).join('')}</tbody></table></div>`,
                footer: `<div class="pagination full-width"><span class="muted small">Page ${pointsPage + 1} of ${pages}</span>
                  <button class="btn btn-sm" type="button" data-pg="-1"${pointsPage === 0 ? ' disabled' : ''}>${icon('chevron-left')}Previous</button>
                  <button class="btn btn-sm" type="button" data-pg="1"${pointsPage + 1 >= pages ? ' disabled' : ''}>Next${icon('chevron-right')}</button></div>`,
            });
            $$('[data-pg]', holder).forEach((b) => b.addEventListener('click', () => {
                pointsPage += Number(b.dataset.pg);
                loadPoints();
            }));
        } catch (err) {
            holder.innerHTML = cardHtml({ title: 'All GPS points', iconName: 'list', body: errorHtml(err.message) });
        }
    }

    async function load() {
        stop();
        if (!form.reportValidity()) return;
        const q = query();
        history.replaceState(null, '', `#/history?${new URLSearchParams({ vehicleId: q.vehicleId, from: q.from, to: q.to }).toString()}`);
        $('[data-notice]', container).innerHTML = '';
        $('[data-current]', container).innerHTML = loadingHtml('Reading the route from the GPS server…');
        $('[data-lists]', container).innerHTML = '';
        $('[data-points]', container).innerHTML = '';
        $('[data-speed-card]', container).innerHTML = '';
        $('[data-playback]', container).hidden = true;
        $('[data-export]', container).disabled = true;
        routeLayer?.clearLayers();
        marker = null;
        try {
            data = await api('/api/history', { query: q });
        } catch (err) {
            if (!alive) return;
            data = null;
            $('[data-current]', container).innerHTML = errorHtml(err.message);
            return;
        }
        if (!alive) return;
        const s = data.summary;
        setKpi(kpis, 'distance', s ? fmtKm(s.distanceKm) : DASH,
            s?.serverDistanceKm !== null && s?.serverDistanceKm !== undefined ? `Device odometer: ${fmtKm(s.serverDistanceKm)}` : 'Straight lines between GPS points');
        setKpi(kpis, 'moving', s ? fmtSeconds(s.movingSeconds) : DASH, s ? `${fmtSeconds(s.durationSeconds)} from first to last point` : '');
        setKpi(kpis, 'stops', s ? fmtNumber(s.stopCount) : DASH, s ? `${fmtSeconds(s.stoppedSeconds)} stopped` : '');
        setKpi(kpis, 'max', s ? fmtSpeed(s.maxSpeedKmh) : DASH, s?.averageMovingSpeedKmh ? `Average while moving ${fmtSpeed(s.averageMovingSpeedKmh)}` : '');
        setKpi(kpis, 'points', fmtNumber(data.totalPoints), data.discardedPoints ? `${fmtNumber(data.discardedPoints)} invalid or impossible points left out` : 'All received points used');
        const notes = [];
        if (data.source === 'UNAVAILABLE') notes.push(alertHtml('warning', esc(data.message), 'triangle-alert'));
        else if (data.message) notes.push(alertHtml('info', esc(data.message), 'info'));
        if (data.downsampled) notes.push(alertHtml('info', `The map shows ${fmtNumber(data.returnedPoints)} of ${fmtNumber(data.totalPoints)} points (stops and ignition changes are always kept). The table and CSV export contain every point.`, 'info'));
        $('[data-notice]', container).innerHTML = notes.join('');
        if (!data.points.length) {
            $('[data-current]', container).innerHTML = emptyHtml(data.message || 'No positions in this period.', { title: 'No route', iconName: 'map-pin' });
            return;
        }
        $('[data-export]', container).disabled = false;
        const seek = $('[data-seek]', container);
        seek.max = String(data.points.length - 1);
        $('[data-playback]', container).hidden = false;
        drawRoute();
        drawSpeed();
        drawLists();
        show(0);
        pointsPage = 0;
        loadPoints();
    }

    form.addEventListener('submit', (e) => {
        e.preventDefault();
        load();
    });
    $$('[data-range]', container).forEach((b) => b.addEventListener('click', () => setRange(b.dataset.range)));
    $('[data-play]', container).addEventListener('click', () => (timer ? stop() : play()));
    $('[data-restart]', container).addEventListener('click', () => {
        stop();
        show(0);
    });
    $('[data-seek]', container).addEventListener('input', (e) => {
        stop();
        show(Number(e.target.value), { follow: true });
    });
    $('[data-speed]', container).addEventListener('change', () => {
        if (timer) play();
    });
    $('[data-export]', container).addEventListener('click', () => download('/api/history/export.csv', query()));
    container.addEventListener('keydown', (e) => {
        if (!data?.points.length || e.target.closest('input, select, textarea')) return;
        if (e.key === ' ') {
            e.preventDefault();
            if (timer) stop();
            else play();
        } else if (e.key === 'ArrowRight') show(index + 1, { follow: true });
        else if (e.key === 'ArrowLeft') show(index - 1, { follow: true });
    });

    if (selected) load();

    return () => {
        alive = false;
        clearInterval(timer);
        map?.remove();
    };
}
