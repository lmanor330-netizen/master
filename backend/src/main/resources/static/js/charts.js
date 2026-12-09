// Lightweight SVG charts (bar, stacked bar, line/area, donut) with hover tooltips.
// No dependencies; colours come from CSS classes (.s1….s7, .s-moving…) so both themes and the accent
// colour apply automatically. Charts re-render on resize and are safe under the strict CSP.
import { esc } from './ui.js';

const NS = 'http://www.w3.org/2000/svg';

function niceMax(value) {
    if (!(value > 0)) return 1;
    const exp = Math.pow(10, Math.floor(Math.log10(value)));
    const f = value / exp;
    const nice = f <= 1 ? 1 : f <= 2 ? 2 : f <= 2.5 ? 2.5 : f <= 5 ? 5 : 10;
    return nice * exp;
}

function compact(value) {
    const abs = Math.abs(value);
    if (abs >= 1e7) return `${+(value / 1e7).toFixed(1)}Cr`.replace('.0', '');
    if (abs >= 1e5) return `${+(value / 1e5).toFixed(1)}L`;
    if (abs >= 1e3) return `${+(value / 1e3).toFixed(1)}k`;
    return String(Math.round(value * 10) / 10);
}

/** Creates the container structure once and re-renders on size changes. */
function mount(el, draw) {
    el.classList.add('chart');
    el.innerHTML = '';
    const tip = document.createElement('div');
    tip.className = 'chart-tooltip';
    tip.hidden = true;
    let lastWidth = 0;
    const render = () => {
        const width = Math.max(260, Math.round(el.clientWidth || 600));
        if (width === lastWidth) return;
        lastWidth = width;
        el.querySelector('svg')?.remove();
        el.prepend(draw(width));
    };
    el.appendChild(tip);
    render();
    const ro = new ResizeObserver(() => render());
    ro.observe(el);
    const showTip = (html, x, y) => {
        tip.innerHTML = html;
        tip.hidden = false;
        const box = el.getBoundingClientRect();
        const w = tip.offsetWidth;
        let left = x - box.left + 12;
        if (left + w > box.width) left = x - box.left - w - 12;
        tip.style.left = `${Math.max(0, left)}px`;
        tip.style.top = `${Math.max(0, y - box.top - tip.offsetHeight - 8)}px`;
    };
    const hideTip = () => { tip.hidden = true; };
    return { showTip, hideTip, destroy: () => ro.disconnect() };
}

function svgEl(name, attrs = {}, cls) {
    const node = document.createElementNS(NS, name);
    for (const [k, v] of Object.entries(attrs)) node.setAttribute(k, v);
    if (cls) node.setAttribute('class', cls);
    return node;
}

function tooltipRows(label, rows) {
    return `<strong>${esc(label)}</strong>${rows.map((r) => `<div class="row"><span class="key"><i class="swatch ${esc(r.cls)}"></i>${esc(r.name)}</span><span>${esc(r.value)}</span></div>`).join('')}`;
}

/**
 * Bar chart. options: { labels: [..], series: [{ name, values: [..], cls: 's1' }], stacked, height,
 * format: (v) => text for tooltips, axisFormat: (v) => text for the y axis, empty: 'message' }
 */
export function barChart(el, { labels, series, stacked = false, height = 240, format = String, axisFormat = compact, empty = 'No data yet' }) {
    const totals = labels.map((_, i) => series.reduce((s, x) => s + (Number(x.values[i]) || 0), 0));
    const max = stacked ? Math.max(...totals, 0) : Math.max(...series.flatMap((s) => s.values.map(Number)), 0);
    if (!(max > 0)) {
        el.classList.add('chart');
        el.innerHTML = `<div class="chart-empty">${esc(empty)}</div>`;
        return { destroy() {} };
    }
    const top = niceMax(max);
    let ctl;
    ctl = mount(el, (width) => {
        const pad = { l: 44, r: 8, t: 10, b: 26 };
        const w = width - pad.l - pad.r;
        const h = height - pad.t - pad.b;
        const svg = svgEl('svg', { viewBox: `0 0 ${width} ${height}`, width, height, role: 'img', 'aria-label': series.map((s) => s.name).join(', ') });
        const grid = svgEl('g', {}, 'grid');
        const axis = svgEl('g', {}, 'axis');
        for (let i = 0; i <= 4; i++) {
            const y = pad.t + h - (h * i) / 4;
            grid.appendChild(svgEl('line', { x1: pad.l, x2: width - pad.r, y1: y, y2: y }, i === 0 ? 'base' : ''));
            const t = svgEl('text', { x: pad.l - 8, y: y + 4 }, 'y');
            t.textContent = axisFormat((top * i) / 4);
            axis.appendChild(t);
        }
        svg.append(grid, axis);
        const band = w / labels.length;
        const groupW = Math.min(band * 0.64, stacked ? 44 : 22 * series.length + 8);
        const barW = stacked ? groupW : groupW / series.length;
        const step = Math.max(1, Math.ceil(labels.length / Math.floor(w / 56)));
        labels.forEach((label, i) => {
            const x0 = pad.l + band * i + (band - groupW) / 2;
            let acc = 0;
            series.forEach((s, j) => {
                const v = Number(s.values[i]) || 0;
                const bh = (h * v) / top;
                const x = stacked ? x0 : x0 + barW * j;
                const y = stacked ? pad.t + h - ((acc + v) * h) / top : pad.t + h - bh;
                acc += v;
                if (v > 0) {
                    const r = Math.min(4, barW / 2, bh);
                    svg.appendChild(svgEl('rect', { x: x + (stacked ? 0 : 1), y, width: Math.max(1, barW - (stacked ? 0 : 2)), height: bh, rx: stacked && j < series.length - 1 ? 0 : r }, `bar ${s.cls}`));
                }
            });
            if (i % step === 0) {
                const t = svgEl('text', { x: pad.l + band * i + band / 2, y: height - 8 }, 'x');
                t.textContent = label;
                axis.appendChild(t);
            }
            const hit = svgEl('rect', { x: pad.l + band * i, y: pad.t, width: band, height: h, 'data-i': i }, 'hit');
            svg.appendChild(hit);
        });
        svg.addEventListener('mousemove', (e) => {
            const i = e.target.getAttribute('data-i');
            if (i === null) return ctl.hideTip();
            const rows = series.map((s) => ({ name: s.name, cls: s.cls, value: format(Number(s.values[i]) || 0) }));
            if (stacked && series.length > 1) rows.push({ name: 'Total', cls: '', value: format(totals[i]) });
            ctl.showTip(tooltipRows(labels[i], rows), e.clientX, e.clientY);
        });
        svg.addEventListener('mouseleave', () => ctl.hideTip());
        return svg;
    });
    return ctl;
}

/** Line chart with optional area fill. Same options as barChart plus `area`. */
export function lineChart(el, { labels, series, height = 240, format = String, axisFormat = compact, area = true, empty = 'No data yet' }) {
    const max = Math.max(...series.flatMap((s) => s.values.map(Number)), 0);
    if (!(max > 0)) {
        el.classList.add('chart');
        el.innerHTML = `<div class="chart-empty">${esc(empty)}</div>`;
        return { destroy() {} };
    }
    const top = niceMax(max);
    let ctl;
    ctl = mount(el, (width) => {
        const pad = { l: 44, r: 12, t: 10, b: 26 };
        const w = width - pad.l - pad.r;
        const h = height - pad.t - pad.b;
        const svg = svgEl('svg', { viewBox: `0 0 ${width} ${height}`, width, height, role: 'img', 'aria-label': series.map((s) => s.name).join(', ') });
        const grid = svgEl('g', {}, 'grid');
        const axis = svgEl('g', {}, 'axis');
        for (let i = 0; i <= 4; i++) {
            const y = pad.t + h - (h * i) / 4;
            grid.appendChild(svgEl('line', { x1: pad.l, x2: width - pad.r, y1: y, y2: y }, i === 0 ? 'base' : ''));
            const t = svgEl('text', { x: pad.l - 8, y: y + 4 }, 'y');
            t.textContent = axisFormat((top * i) / 4);
            axis.appendChild(t);
        }
        svg.append(grid, axis);
        const xs = labels.map((_, i) => pad.l + (labels.length === 1 ? w / 2 : (w * i) / (labels.length - 1)));
        const ys = (s) => s.values.map((v) => pad.t + h - (h * (Number(v) || 0)) / top);
        const step = Math.max(1, Math.ceil(labels.length / Math.floor(w / 56)));
        labels.forEach((label, i) => {
            if (i % step !== 0) return;
            const t = svgEl('text', { x: xs[i], y: height - 8 }, 'x');
            t.textContent = label;
            axis.appendChild(t);
        });
        series.forEach((s) => {
            const y = ys(s);
            const d = xs.map((x, i) => `${i ? 'L' : 'M'}${x.toFixed(1)},${y[i].toFixed(1)}`).join('');
            if (area) svg.appendChild(svgEl('path', { d: `${d}L${xs[xs.length - 1]},${pad.t + h}L${xs[0]},${pad.t + h}Z` }, `area ${s.cls}`));
            svg.appendChild(svgEl('path', { d }, `line ${s.cls}`));
            xs.forEach((x, i) => svg.appendChild(svgEl('circle', { cx: x, cy: y[i], r: 3.5 }, `point ${s.cls}`)));
        });
        const band = labels.length > 1 ? w / (labels.length - 1) : w;
        labels.forEach((_, i) => svg.appendChild(svgEl('rect', { x: xs[i] - band / 2, y: pad.t, width: band, height: h, 'data-i': i }, 'hit')));
        svg.addEventListener('mousemove', (e) => {
            const i = e.target.getAttribute('data-i');
            if (i === null) return ctl.hideTip();
            ctl.showTip(tooltipRows(labels[i], series.map((s) => ({ name: s.name, cls: s.cls, value: format(Number(s.values[i]) || 0) }))), e.clientX, e.clientY);
        });
        svg.addEventListener('mouseleave', () => ctl.hideTip());
        return svg;
    });
    return ctl;
}

/** Donut chart. options: { segments: [{ label, value, cls }], center, sub, format, size, empty } */
export function donutChart(el, { segments, center = '', sub = '', format = String, size = 180, empty = 'No data yet' }) {
    const total = segments.reduce((s, x) => s + (Number(x.value) || 0), 0);
    if (!(total > 0)) {
        el.classList.add('chart');
        el.innerHTML = `<div class="chart-empty">${esc(empty)}</div>`;
        return { destroy() {} };
    }
    let ctl;
    ctl = mount(el, () => {
        const r = size / 2;
        const inner = r * 0.66;
        const svg = svgEl('svg', { viewBox: `0 0 ${size} ${size}`, width: size, height: size, role: 'img', 'aria-label': segments.map((s) => `${s.label} ${s.value}`).join(', ') });
        let angle = -Math.PI / 2;
        segments.filter((s) => Number(s.value) > 0).forEach((s) => {
            const a = (Number(s.value) / total) * Math.PI * 2;
            const end = angle + Math.min(a, Math.PI * 2 - 0.0001);
            const large = end - angle > Math.PI ? 1 : 0;
            const p = (ang, rad) => `${(r + rad * Math.cos(ang)).toFixed(2)},${(r + rad * Math.sin(ang)).toFixed(2)}`;
            const d = `M${p(angle, r)}A${r},${r} 0 ${large} 1 ${p(end, r)}L${p(end, inner)}A${inner},${inner} 0 ${large} 0 ${p(angle, inner)}Z`;
            const path = svgEl('path', { d, 'data-label': s.label, 'data-value': format(Number(s.value)), 'data-pct': `${Math.round((Number(s.value) / total) * 100)}%`, 'data-cls': s.cls }, `slice ${s.cls}`);
            svg.appendChild(path);
            angle += a;
        });
        const c = svgEl('text', { x: r, y: r + 4 }, 'donut-center');
        c.textContent = center;
        const t = svgEl('text', { x: r, y: r + 22 }, 'donut-sub');
        t.textContent = sub;
        svg.append(c, t);
        svg.addEventListener('mousemove', (e) => {
            const label = e.target.getAttribute('data-label');
            if (!label) return ctl.hideTip();
            ctl.showTip(tooltipRows(label, [{ name: e.target.getAttribute('data-pct'), cls: e.target.getAttribute('data-cls'), value: e.target.getAttribute('data-value') }]), e.clientX, e.clientY);
        });
        svg.addEventListener('mouseleave', () => ctl.hideTip());
        return svg;
    });
    return ctl;
}

/** Legend markup for a list of { label, cls, value? }. */
export function legendHtml(items, className = 'legend') {
    return `<div class="${className}">${items.map((i) => `<span class="legend-item"><span class="legend-key"><i class="swatch ${esc(i.cls)}"></i> ${esc(i.label)}</span>${i.value !== undefined ? `<span>${esc(i.value)}</span>` : ''}</span>`).join('')}</div>`;
}

/** Short month label from "2026-07". */
export function monthLabel(ym) {
    const [y, m] = ym.split('-').map(Number);
    return new Date(y, m - 1, 1).toLocaleDateString(undefined, { month: 'short' });
}
