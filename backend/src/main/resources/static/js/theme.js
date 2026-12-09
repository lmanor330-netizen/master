// Theme (light / dark / system, saved per browser) and accent colour (saved on the server by an admin).

const THEME_KEY = 'fleetpro.theme';
const ACCENT_KEY = 'fleetpro.accent';
const listeners = new Set();
const media = window.matchMedia('(prefers-color-scheme: dark)');

export function themePreference() {
    try {
        return localStorage.getItem(THEME_KEY) || 'light';
    } catch {
        return 'light';
    }
}

export function effectiveTheme() {
    return document.documentElement.getAttribute('data-theme') === 'dark' ? 'dark' : 'light';
}

function apply() {
    const pref = themePreference();
    const dark = pref === 'dark' || (pref === 'system' && media.matches);
    document.documentElement.setAttribute('data-theme', dark ? 'dark' : 'light');
    listeners.forEach((fn) => fn(effectiveTheme()));
}

export function setTheme(pref) {
    try {
        localStorage.setItem(THEME_KEY, pref);
    } catch {
        // storage blocked: the choice lasts for this page only
    }
    apply();
}

export function onThemeChange(fn) {
    listeners.add(fn);
    return () => listeners.delete(fn);
}

media.addEventListener('change', () => {
    if (themePreference() === 'system') apply();
});

/** Applies the organisation accent colour (validated #RRGGBB) and remembers it to avoid a flash next load. */
export function setAccent(color) {
    const valid = typeof color === 'string' && /^#[0-9A-Fa-f]{6}$/.test(color);
    if (valid) {
        document.documentElement.style.setProperty('--primary', color);
    } else {
        document.documentElement.style.removeProperty('--primary');
    }
    try {
        if (valid) localStorage.setItem(ACCENT_KEY, color);
        else localStorage.removeItem(ACCENT_KEY);
    } catch {
        // ignore
    }
}
