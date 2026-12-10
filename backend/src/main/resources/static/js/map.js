// Leaflet fleet map shared by the Dashboard and Live Tracking pages.
import { badge, demoBadge, esc, fmtAgo, fmtDateTime, fmtNumber, icon } from './ui.js';

const STATUS_CLASS = { MOVING: 'moving', IDLING: 'idling', PARKED: 'parked', OFFLINE: 'offline' };
/** Map start view before any vehicle is known (change to your region). */
export const DEFAULT_VIEW = { center: [10.8, 79], zoom: 7 };

export function vehicleKey(v) {
    return v.vehicleId ? `v${v.vehicleId}` : `d${v.deviceId ?? v.registrationNumber}`;
}

export function vehicleTitle(v) {
    return v.registrationNumber || v.name || `Device ${v.deviceId}`;
}

export const hasPosition = (v) => v.latitude !== null && v.latitude !== undefined && v.longitude !== null && v.longitude !== undefined;

export function locationText(v) {
    if (v.address) return v.address;
    if (hasPosition(v)) return `${v.latitude.toFixed(4)}, ${v.longitude.toFixed(4)}`;
    return 'No position reported';
}

export const statusClass = (v) => STATUS_CLASS[v.status] || (hasPosition(v) ? 'unknown' : 'no_gps');
export const speedText = (v) => (v.speedKmh === null || v.speedKmh === undefined ? '—' : `${fmtNumber(v.speedKmh)} km/h`);

function popupHtml(v) {
    return `<div class="popup">
        <h3>${esc(vehicleTitle(v))}${v.demo ? demoBadge() : ''}</h3>
        ${v.name && v.registrationNumber ? `<p>${esc(v.name)}</p>` : ''}
        <p>${badge(v.status)} <strong>${esc(speedText(v))}</strong></p>
        <p>Driver: <strong>${esc(v.driverName || '—')}</strong></p>
        ${v.deviceName ? `<p>Device: <strong>${esc(v.deviceName)}</strong></p>` : ''}
        <p>${esc(locationText(v))}</p>
        <p>GPS position ${esc(fmtAgo(v.lastFix || v.lastUpdate))} · ${esc(fmtDateTime(v.lastFix || v.lastUpdate))}${v.positionStale ? ' <strong>(last known position, not current)</strong>' : ''}</p>
        ${v.vehicleId && !v.demo ? `<p><a href="#/history?vehicleId=${encodeURIComponent(v.vehicleId)}">Route history</a></p>` : ''}
        ${v.demo ? '<p><em>Simulated position, not real GPS data.</em></p>' : ''}
      </div>`;
}

/** A Leaflet map with OpenStreetMap tiles, or null (with a message in the element) when Leaflet failed to load. */
export function createBaseMap(element, { center = DEFAULT_VIEW.center, zoom = DEFAULT_VIEW.zoom } = {}) {
    if (!window.L) {
        element.innerHTML = `<div class="state error">${icon('triangle-alert')}<p>The map library failed to load.</p></div>`;
        return null;
    }
    const map = L.map(element, { zoomControl: true }).setView(center, zoom);
    L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
        attribution: '&copy; <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap</a> contributors',
        maxZoom: 19,
        // OpenStreetMap's tile usage policy requires a Referer; send the site origin only.
        referrerPolicy: 'strict-origin-when-cross-origin',
    }).addTo(map);
    return map;
}

/** Rotation class in 10° steps (inline styles are not allowed by the Content Security Policy). */
export const headingClass = (course) => `rot-${((Math.round(Number(course) / 10) % 36) + 36) % 36}`;

/** Marker body: a heading arrow when moving with a known course, otherwise a status icon. */
function markerBody(v) {
    if (v.status === 'MOVING' && v.course !== null && v.course !== undefined && Number.isFinite(Number(v.course))) {
        return `<span class="vmarker-heading ${headingClass(v.course)}">${icon('navigation-2')}</span>`;
    }
    return icon(v.status === 'IDLING' ? 'power' : v.status === 'OFFLINE' ? 'wifi-off' : 'truck');
}

export class FleetMap {
    /** options: { onSelect(key, vehicle), popups (default true) } */
    constructor(element, { onSelect = null, popups = true } = {}) {
        this.markers = new Map();
        this.vehicles = new Map();
        this.selected = null;
        this.fitted = false;
        this.onSelect = onSelect;
        this.popups = popups;
        this.map = createBaseMap(element);
        if (!this.map) return;
        // Marker clustering keeps large fleets readable; plain layer if the plugin failed to load.
        this.layer = (L.markerClusterGroup
            ? L.markerClusterGroup({
                showCoverageOnHover: false, maxClusterRadius: 45, disableClusteringAtZoom: 16, chunkedLoading: true,
                iconCreateFunction: clusterIcon,
            })
            : L.layerGroup()).addTo(this.map);
    }

    markerIcon(v, key) {
        const cls = `vmarker ${statusClass(v)}${v.demo ? ' demo' : ''}${v.positionStale ? ' stale' : ''}${key === this.selected ? ' is-selected' : ''}`;
        const title = v.positionStale ? ' title="Last known position (old)"' : '';
        return L.divIcon({ className: 'vmarker-wrap', html: `<div class="${cls}"${title}>${markerBody(v)}</div>`, iconSize: [30, 30], iconAnchor: [15, 15], popupAnchor: [0, -14] });
    }

    update(vehicles) {
        if (!this.map) return;
        const seen = new Set();
        for (const v of vehicles) {
            if (!hasPosition(v)) continue;
            const key = vehicleKey(v);
            seen.add(key);
            this.vehicles.set(key, v);
            let marker = this.markers.get(key);
            if (marker) {
                const old = marker.getLatLng();
                if (old.lat !== v.latitude || old.lng !== v.longitude) {
                    // Clustered markers must be re-added to move between clusters.
                    this.layer.removeLayer(marker);
                    marker.setLatLng([v.latitude, v.longitude]);
                    this.layer.addLayer(marker);
                }
                marker.setIcon(this.markerIcon(v, key));
                if (this.popups) marker.setPopupContent(popupHtml(v));
            } else {
                marker = L.marker([v.latitude, v.longitude], { icon: this.markerIcon(v, key), title: vehicleTitle(v), keyboard: true, riseOnHover: true });
                if (this.popups) marker.bindPopup(popupHtml(v));
                marker.on('click', () => this.onSelect?.(key, this.vehicles.get(key)));
                this.layer.addLayer(marker);
                this.markers.set(key, marker);
            }
        }
        for (const [key, marker] of this.markers) {
            if (!seen.has(key)) {
                this.layer.removeLayer(marker);
                this.markers.delete(key);
                this.vehicles.delete(key);
            }
        }
        if (!this.fitted && this.markers.size) {
            this.fitAll({ animate: false });
            this.fitted = true;
        }
    }

    fitAll({ animate = true } = {}) {
        if (!this.map || !this.markers.size) return false;
        const bounds = L.latLngBounds([...this.markers.values()].map((m) => m.getLatLng()));
        this.map.fitBounds(bounds, { padding: [48, 48], maxZoom: 13, animate });
        return true;
    }

    select(key) {
        const prev = this.selected;
        this.selected = key;
        for (const k of [prev, key]) {
            const m = k && this.markers.get(k);
            if (m) m.setIcon(this.markerIcon(this.vehicles.get(k), k));
        }
    }

    focus(key, { popup = this.popups } = {}) {
        const marker = this.markers.get(key);
        if (!marker || !this.map) return false;
        this.select(key);
        const show = () => {
            if (!this.map) return;
            this.map.setView(marker.getLatLng(), Math.max(this.map.getZoom(), 16));
            if (popup) marker.openPopup();
        };
        if (this.layer.zoomToShowLayer && !this.layer.getVisibleParent?.(marker)) show();
        else if (this.layer.zoomToShowLayer) this.layer.zoomToShowLayer(marker, show);
        else show();
        return true;
    }

    invalidate() {
        this.map?.invalidateSize();
    }

    destroy() {
        if (this.map) {
            this.map.stop();
            this.map.off();
        }
        this.map?.remove();
        this.map = null;
    }
}

/** Cluster bubble: vehicle count, coloured by whether any vehicle in it is moving. */
function clusterIcon(cluster) {
    const children = cluster.getAllChildMarkers();
    const count = children.length;
    const moving = children.some((m) => m.options.icon?.options?.html?.includes('vmarker moving'));
    const size = count < 10 ? 'sm' : count < 50 ? 'md' : 'lg';
    const px = { sm: 34, md: 40, lg: 48 }[size];
    return L.divIcon({ className: 'vcluster-wrap', html: `<div class="vcluster ${size}${moving ? ' has-moving' : ''}"><span>${count}</span></div>`,
        iconSize: [px, px] });
}

export const LEGEND = `<div class="map-legend">
    <span><i class="moving"></i>Moving</span>
    <span><i class="idling"></i>Idling</span>
    <span><i class="parked"></i>Parked</span>
    <span><i class="offline"></i>Offline</span>
    <span><i class="unknown"></i>Unknown</span>
  </div>`;
