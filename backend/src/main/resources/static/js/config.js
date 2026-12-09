// =============================================================================================
// FleetPro UI configuration — change navigation, labels and behaviour here without touching pages.
// Colours, fonts, spacing and radii live in css/tokens.css. Company name and accent colour can also
// be set without code in Settings → Appearance (stored on the server, shown to every user).
// =============================================================================================

export const APP = {
    productName: 'FleetPro',
    tagline: 'Fleet operations platform',
    copyright: `© ${new Date().getFullYear()} FleetPro`,
    defaultRoute: 'dashboard',
    /** Live GPS refresh (the server caches Traccar for 10 s, so lower values gain nothing). */
    liveRefreshMs: 15000,
    /** Header GPS status and notification refresh while on non-map pages. */
    statusRefreshMs: 60000,
    alertsRefreshMs: 300000,
    /** Months shown in trend charts (max 12). */
    trendMonths: 6,
    pageSizes: [10, 25, 50, 100],
    defaultPageSize: 25,
};

/**
 * Sidebar groups and pages. `route` must match a module in js/pages/ (see ROUTES in app.js);
 * `icon` is a name from js/icons.js; `title` / `subtitle` appear in the header and page heading.
 */
export const NAVIGATION = [
    {
        label: 'Overview',
        items: [
            { route: 'dashboard', label: 'Dashboard', icon: 'layout-dashboard', title: 'Dashboard', subtitle: 'Fleet performance at a glance' },
            { route: 'live', label: 'Live Tracking', icon: 'map', title: 'Live Tracking', subtitle: 'Real-time GPS positions, refreshed every 15 seconds' },
        ],
    },
    {
        label: 'Fleet Operations',
        items: [
            { route: 'vehicles', label: 'Vehicles', icon: 'truck', title: 'Vehicles', subtitle: 'Register vehicles, link GPS devices and assign drivers' },
            { route: 'drivers', label: 'Drivers', icon: 'users', title: 'Drivers', subtitle: 'Driver records, licences and vehicle assignments' },
            { route: 'trips', label: 'Trips', icon: 'route', title: 'Trips', subtitle: 'Plan, dispatch and complete trips' },
            { route: 'maintenance', label: 'Maintenance', icon: 'wrench', title: 'Maintenance', subtitle: 'Service schedule, history and costs' },
        ],
    },
    {
        label: 'Finance',
        items: [
            { route: 'fuel', label: 'Fuel', icon: 'fuel', title: 'Fuel Management', subtitle: 'Fill-ups, consumption and mileage' },
            { route: 'expenses', label: 'Expenses', icon: 'receipt', title: 'Expenses', subtitle: 'Tolls, repairs, insurance, permits and other costs' },
        ],
    },
    {
        label: 'Analytics',
        items: [
            { route: 'reports', label: 'Reports', icon: 'chart-column', title: 'Reports', subtitle: 'Utilization, trips, fuel and expenses with CSV export' },
        ],
    },
    {
        label: 'Administration',
        items: [
            { route: 'settings', label: 'Settings', icon: 'settings', title: 'Settings', subtitle: 'GPS integration, appearance, users and your account' },
        ],
    },
];

/** Status → badge tone. Tones map to .badge.success / .warning / .error / .info / .primary / .violet in components.css. */
export const STATUS_TONES = {
    // live GPS
    MOVING: 'success', PARKED: 'warning', OFFLINE: 'error', UNKNOWN: '', NO_GPS: 'violet',
    // records
    ACTIVE: 'success', INACTIVE: '', IN_MAINTENANCE: 'warning', ON_LEAVE: 'info',
    PLANNED: 'info', IN_PROGRESS: 'primary', COMPLETED: 'success', CANCELLED: '',
    SCHEDULED: 'info', OVERDUE: 'error', EXPIRED: 'error', DUE_SOON: 'warning',
};

export const STATUS_LABELS = { NO_GPS: 'No GPS', IN_PROGRESS: 'In progress', DUE_SOON: 'Due soon' };

/** Accent presets offered in Settings → Appearance. */
export const ACCENT_PRESETS = ['#2563EB', '#4F46E5', '#7C3AED', '#0891B2', '#0F766E', '#15803D', '#EA580C', '#DB2777'];
