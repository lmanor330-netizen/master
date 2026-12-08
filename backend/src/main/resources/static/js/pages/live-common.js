// Live data helpers: auto-refresh and clear LIVE / DEMO labelling.
import { api } from '../api.js';
import { $, esc } from '../ui.js';

export const REFRESH_MS = 15000;

/** Header badge so the data source is visible on every live view. */
export function showSourceBadge(snapshot) {
    const el = $('#data-badge');
    if (!snapshot) {
        el.hidden = true;
        return;
    }
    const map = {
        LIVE: ['live', '● LIVE GPS · Traccar'],
        DEMO: ['demo', '◌ DEMO DATA · simulated'],
        UNAVAILABLE: ['unavailable', '○ GPS unavailable'],
    };
    const [cls, text] = map[snapshot.source] || map.UNAVAILABLE;
    el.className = `data-badge ${cls}`;
    el.textContent = text;
    el.hidden = false;
}

/** Banner above live content for DEMO and UNAVAILABLE sources. */
export function sourceNotice(snapshot) {
    if (snapshot.source === 'DEMO') {
        return `<div class="demo-banner" role="status">DEMO MODE — all positions, speeds and statuses on this page are simulated
            and are NOT real GPS data. ${esc(snapshot.message || '')}</div>`;
    }
    if (snapshot.source === 'UNAVAILABLE') {
        return `<div class="alert warn" role="status">${esc(snapshot.message || 'Live GPS data is unavailable.')}</div>`;
    }
    return '';
}

/**
 * Polls /api/live every 15 seconds (skipping while the tab is hidden) and calls onData / onError.
 * Returns a stop function.
 */
export function pollLive(onData, onError) {
    let stopped = false;
    let timer = null;
    async function tick() {
        if (stopped) return;
        if (!document.hidden) {
            try {
                const snapshot = await api('/api/live');
                if (!stopped) onData(snapshot);
            } catch (err) {
                if (!stopped) onError(err);
            }
        }
        if (!stopped) timer = setTimeout(tick, REFRESH_MS);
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
        showSourceBadge(null);
    };
}
