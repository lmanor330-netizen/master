// Helpers shared by page modules: page heading, KPI rows, analytics loaders and chart lifecycles.
import { api } from '../api.js';
import { APP } from '../config.js';
import { cardHtml, esc, fmtMoney, icon, isoDate } from '../ui.js';

/** Sub-heading under the header title, with optional action buttons on the right. */
export function pageHead(meta, actions = '') {
    return `<div class="page-head"><p>${esc(meta?.subtitle || '')}</p>${actions ? `<div class="actions">${actions}</div>` : ''}</div>`;
}

export const kpiRow = (items, attrs = '') => `<div class="kpi-grid" ${attrs}>${items.join('')}</div>`;

export const loadSummary = () => api('/api/analytics/summary');
export const loadTrends = (months = APP.trendMonths) => api('/api/analytics/trends', { query: { months } }).then((t) => t.months);

/** Card with an empty chart container (charts are drawn after the HTML is in the page). */
export function chartCard(key, title, subtitle = '', { iconName = '', actions = '', footer = '' } = {}) {
    return cardHtml({ title, subtitle, iconName, actions, footer, body: `<div class="chart" data-chart="${esc(key)}"></div>` });
}

/** Keeps chart controllers so a page can destroy them when it is left. */
export function chartSet() {
    const charts = [];
    return {
        add(ctl) {
            if (ctl) charts.push(ctl);
            return ctl;
        },
        destroy() {
            charts.splice(0).forEach((c) => c.destroy());
        },
    };
}

/** Live GPS status per registered vehicle id (best effort: empty when GPS is unavailable). */
export async function liveByVehicle() {
    try {
        const snapshot = await api('/api/live');
        return { source: snapshot.source, map: new Map(snapshot.vehicles.filter((v) => v.vehicleId).map((v) => [v.vehicleId, v])) };
    } catch {
        return { source: 'UNAVAILABLE', map: new Map() };
    }
}

export const money = (v) => fmtMoney(v);
export const moneyCompact = (v) => fmtMoney(v, { compact: true });

/** Last (current, partial) month and the one before it from a trends series. */
export function lastTwo(months) {
    return { cur: months[months.length - 1] || {}, prev: months[months.length - 2] || {} };
}

/**
 * Month-to-date totals and the same days of last month, from the report endpoints, so comparisons are
 * like for like (e.g. 1–9 December vs 1–9 November). Each side: { util: UtilizationRow, money: FuelExpenseRow }.
 */
export async function monthToDate() {
    const now = new Date();
    const curFrom = isoDate(new Date(now.getFullYear(), now.getMonth(), 1));
    const curTo = isoDate(now);
    const prevMonthEnd = new Date(now.getFullYear(), now.getMonth(), 0);
    const prevFrom = isoDate(new Date(prevMonthEnd.getFullYear(), prevMonthEnd.getMonth(), 1));
    const prevTo = isoDate(new Date(prevMonthEnd.getFullYear(), prevMonthEnd.getMonth(), Math.min(now.getDate(), prevMonthEnd.getDate())));
    const side = async (from, to) => {
        const [util, money] = await Promise.all([
            api('/api/reports/utilization', { query: { from, to } }),
            api('/api/reports/fuel-expenses', { query: { from, to } }),
        ]);
        return { util: util.totals, money: money.totals, categories: money.expensesByCategory };
    };
    const [cur, prev] = await Promise.all([side(curFrom, curTo), side(prevFrom, prevTo)]);
    return { cur, prev };
}

export const sectionTitle = (text, iconName) => `<h3 class="section-title">${iconName ? icon(iconName) : ''}${esc(text)}</h3>`;

export const PAYMENT_METHODS = ['CASH', 'UPI', 'CARD', 'BANK_TRANSFER', 'FUEL_CARD', 'CHEQUE', 'CREDIT', 'OTHER'];
