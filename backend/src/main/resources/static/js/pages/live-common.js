// Live data helpers: auto-refresh and clear LIVE / DEMO / UNAVAILABLE labelling.
import { api } from '../api.js';
import { APP } from '../config.js';
import { setGpsStatus } from '../shell.js';
import { esc, icon } from '../ui.js';

export const REFRESH_MS = APP.liveRefreshMs;

/** Banner above live content for DEMO and UNAVAILABLE sources (nothing for LIVE). */
export function sourceNotice(snapshot) {
    if (snapshot.source === 'DEMO') {
        return `<div class="source-banner demo" role="status">${icon('triangle-alert')}<div><strong>Demo mode</strong> — every position,
            speed and status on this page is simulated and is NOT real GPS data. ${esc(snapshot.message || '')}</div></div>`;
    }
    if (snapshot.source === 'UNAVAILABLE') {
        return `<div class="source-banner unavailable" role="status">${icon('wifi-off')}<div><strong>Live GPS unavailable.</strong>
            ${esc(snapshot.message || 'Positions cannot be shown right now.')}</div></div>`;
    }
    return '';
}

/**
 * Polls /api/live every 15 seconds (skipping while the tab is hidden), calls onData / onError and keeps the
 * header GPS status in step. Returns a stop function.
 */
export function pollLive(onData, onError) {
    let stopped = false;
    let timer = null;
    async function tick() {
        if (stopped) return;
        if (!document.hidden) {
            try {
                const snapshot = await api('/api/live');
                if (!stopped) {
                    setGpsStatus(snapshot);
                    onData(snapshot);
                }
            } catch (err) {
                if (!stopped) {
                    setGpsStatus({ source: 'UNAVAILABLE', message: err.message });
                    onError(err);
                }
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
    };
}
