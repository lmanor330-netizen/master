// Leaflet fleet map shared by the Dashboard and Live Tracking pages.
import { badge, demoBadge, esc, fmtAgo, fmtDateTime, fmtNumber, icon } from './ui.js';

const STATUS_CLASS = { MOVING: 'moving', PARKED: 'parked', OFFLINE: 'offline' };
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
        <p>${esc(locationText(v))}</p>
        <p>Updated ${esc(fmtAgo(v.lastUpdate))} · ${esc(fmtDateTime(v.lastUpdate))}</p>
        ${v.demo ? '<p><em>Simulated position, not real GPS data.</em></p>' : ''}
      </div>`;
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
        if (!window.L) {
            element.innerHTML = `<div class="state error">${icon('triangle-alert')}<p>The map library failed to load.</p></div>`;
            this.map = null;
            return;
        }
        this.map = L.map(element, { zoomControl: true }).setView(DEFAULT_VIEW.center, DEFAULT_VIEW.zoom);
        L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
            attribution: '&copy; <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap</a> contributors',
            maxZoom: 19,
            // OpenStreetMap's tile usage policy requires a Referer; send the site origin only.
            referrerPolicy: 'strict-origin-when-cross-origin',
        }).addTo(this.map);
    }

    markerIcon(v, key) {
        const cls = `vmarker ${statusClass(v)}${v.demo ? ' demo' : ''}${key === this.selected ? ' is-selected' : ''}`;
        return L.divIcon({ className: 'vmarker-wrap', html: `<div class="${cls}">${icon(v.status === 'MOVING' ? 'navigation' : 'truck')}</div>`, iconSize: [30, 30], iconAnchor: [15, 15], popupAnchor: [0, -14] });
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
                marker.setLatLng([v.latitude, v.longitude]);
                marker.setIcon(this.markerIcon(v, key));
                if (this.popups) marker.setPopupContent(popupHtml(v));
            } else {
                marker = L.marker([v.latitude, v.longitude], { icon: this.markerIcon(v, key), title: vehicleTitle(v), keyboard: true, riseOnHover: true });
                if (this.popups) marker.bindPopup(popupHtml(v));
                marker.on('click', () => this.onSelect?.(key, this.vehicles.get(key)));
                marker.addTo(this.map);
                this.markers.set(key, marker);
            }
        }
        for (const [key, marker] of this.markers) {
            if (!seen.has(key)) {
                marker.remove();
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
        this.map.setView(marker.getLatLng(), Math.max(this.map.getZoom(), 14));
        if (popup) marker.openPopup();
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

export const LEGEND = `<div class="map-legend">
    <span><i class="moving"></i>Moving</span>
    <span><i class="parked"></i>Parked</span>
    <span><i class="offline"></i>Offline</span>
    <span><i class="unknown"></i>Unknown</span>
  </div>`;
