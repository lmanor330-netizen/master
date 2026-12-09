// Applies the saved theme before the page paints (loaded as a small blocking script to avoid a flash).
(function () {
    try {
        var pref = localStorage.getItem('fleetpro.theme') || 'light';
        var dark = pref === 'dark' || (pref === 'system' && window.matchMedia('(prefers-color-scheme: dark)').matches);
        document.documentElement.setAttribute('data-theme', dark ? 'dark' : 'light');
        var accent = localStorage.getItem('fleetpro.accent');
        if (accent && /^#[0-9A-Fa-f]{6}$/.test(accent)) document.documentElement.style.setProperty('--primary', accent);
        if (localStorage.getItem('fleetpro.sidebar') === 'collapsed') document.documentElement.classList.add('nav-collapsed');
    } catch (e) {
        document.documentElement.setAttribute('data-theme', 'light');
    }
}());
