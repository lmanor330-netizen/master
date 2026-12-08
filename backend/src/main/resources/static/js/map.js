// Leaflet fleet map shared by the Dashboard and Live Tracking pages.
import { badge, esc, fmtAgo, fmtDateTime, fmtNumber } from './ui.js';

const STATUS_CLASS = { MOVING: 'moving', PARKED: 'parked', OFFLINE: 'offline' };

export function vehicleKey(v) {
    return v.vehicleId ? `v${v.vehicleId}` : `d${v.deviceId ?? v.registrationNumber}`;
}

export function vehicleTitle(v) {
    return v.registrationNumber || v.name || `Device ${v.deviceId}`;
}

export function locationText(v) {
    if (v.address) return v.address;
    if (v.latitude !== null && v.latitude !== undefined) return `${v.latitude.toFixed(4)}, ${v.longitude.toFixed(4)}`;
    return '—';
}

function popupHtml(v) {
    return `<div class="popup">
        <h3>${esc(vehicleTitle(v))}${v.demo ? '<span class="demo-tag">DEMO</span>' : ''}</h3>
        ${v.name && v.registrationNumber ? `<p>${esc(v.name)}</p>` : ''}
        <p>Status: ${badge(v.status)}</p>
        <p>Speed: <strong>${v.speedKmh === null || v.speedKmh === undefined ? '—' : `${fmtNumber(v.speedKmh)} km/h`}</strong></p>
        <p>Driver: ${esc(v.driverName || '—')}</p>
        <p>Location: ${esc(locationText(v))}</p>
        <p>Last updated: ${esc(fmtDateTime(v.lastUpdate))} (${esc(fmtAgo(v.lastUpdate))})</p>
        ${v.demo ? '<p><em>Simulated position, not real GPS data.</em></p>' : ''}
      </div>`;
}

export class FleetMap {
    constructor(element) {
        if (!window.L) {
            element.innerHTML = '<div class="state error">The map library failed to load.</div>';
            this.map = null;
            return;
        }
        this.map = L.map(element).setView([10.8, 79], 7);
        L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
            attribution: '&copy; <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap</a> contributors',
            maxZoom: 19,
            // OpenStreetMap's tile usage policy requires a Referer; send the site origin only.
            referrerPolicy: 'strict-origin-when-cross-origin',
        }).addTo(this.map);
        this.markers = new Map();
        this.fitted = false;
    }

    update(vehicles) {
        if (!this.map) return;
        const seen = new Set();
        for (const v of vehicles) {
            if (v.latitude === null || v.latitude === undefined || v.longitude === null || v.longitude === undefined) continue;
            const key = vehicleKey(v);
            seen.add(key);
            const cls = `marker-pin ${STATUS_CLASS[v.status] || 'unknown'}${v.demo ? ' demo' : ''}`;
            const icon = L.divIcon({ className: '', html: `<div class="${cls}"></div>`, iconSize: [18, 18], iconAnchor: [9, 9] });
            let marker = this.markers.get(key);
            if (marker) {
                marker.setLatLng([v.latitude, v.longitude]);
                marker.setIcon(icon);
                marker.setPopupContent(popupHtml(v));
            } else {
                marker = L.marker([v.latitude, v.longitude], { icon, title: vehicleTitle(v), keyboard: true })
                    .bindPopup(popupHtml(v))
                    .addTo(this.map);
                this.markers.set(key, marker);
            }
        }
        for (const [key, marker] of this.markers) {
            if (!seen.has(key)) {
                marker.remove();
                this.markers.delete(key);
            }
        }
        if (!this.fitted && this.markers.size) {
            const bounds = L.latLngBounds([...this.markers.values()].map((m) => m.getLatLng()));
            this.map.fitBounds(bounds, { padding: [40, 40], maxZoom: 12 });
            this.fitted = true;
        }
    }

    focus(key) {
        const marker = this.markers.get(key);
        if (!marker || !this.map) return false;
        this.map.setView(marker.getLatLng(), Math.max(this.map.getZoom(), 13));
        marker.openPopup();
        return true;
    }

    invalidate() {
        this.map?.invalidateSize();
    }

    destroy() {
        this.map?.remove();
        this.map = null;
    }
}

export const LEGEND = `<div class="legend">
    <span><i class="marker-pin moving"></i>Moving</span>
    <span><i class="marker-pin parked"></i>Parked</span>
    <span><i class="marker-pin offline"></i>Offline</span>
    <span><i class="marker-pin unknown"></i>Unknown</span>
  </div>`;
