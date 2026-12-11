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
    /** Number and date format: en-IN gives 1,23,456 and 05 Dec 2026. */
    locale: 'en-IN',
    /** Live GPS refresh (the server caches Traccar for 10 s, so lower values gain nothing). */
    liveRefreshMs: 15000,
    /** Header GPS status and notification refresh while on non-map pages. */
    statusRefreshMs: 60000,
    alertsRefreshMs: 60000,
    /** Months shown in trend charts (max 12). */
    trendMonths: 6,
    pageSizes: [10, 25, 50, 100],
    defaultPageSize: 25,
};

/**
 * Sidebar groups and pages. `route` must match a module in js/pages/ (see ROUTES in app.js);
 * `icon` is a name from js/icons.js; `title` / `subtitle` appear in the header and page heading.
 * `perm` hides the item from users without that permission (the server enforces it regardless).
 */
export const NAVIGATION = [
    {
        label: 'Overview',
        items: [
            { route: 'dashboard', label: 'Dashboard', icon: 'layout-dashboard', title: 'Dashboard', subtitle: 'Fleet performance at a glance' },
        ],
    },
    {
        label: 'GPS & Telematics',
        items: [
            { route: 'live', perm: 'GPS_VIEW', label: 'Live Tracking', icon: 'map', title: 'Live Tracking', subtitle: 'Real-time GPS positions, refreshed every 15 seconds' },
            { route: 'gps-devices', perm: 'GPS_VIEW', label: 'GPS Devices', icon: 'satellite', title: 'GPS Devices', subtitle: 'Register, connect and manage trackers and phones' },
            { route: 'history', perm: 'GPS_VIEW', label: 'Route History', icon: 'history', title: 'Route History', subtitle: 'Where a vehicle went: playback, stops, speed and ignition from stored GPS positions' },
            { route: 'geofences', perm: 'GPS_VIEW', label: 'Geofences', icon: 'hexagon', title: 'Geofences', subtitle: 'Warehouses, customer sites, parking and restricted areas with entry and exit alerts' },
            { route: 'alerts', perm: 'GPS_VIEW', label: 'Alerts', icon: 'bell-ring', title: 'Alerts', subtitle: 'Overspeed, geofence, offline, idling, maintenance and expiry alerts, and their rules' },
        ],
    },
    {
        label: 'Fleet Operations',
        items: [
            { route: 'vehicles', perm: 'FLEET_VIEW', label: 'Vehicles', icon: 'truck', title: 'Vehicles', subtitle: 'Register vehicles, link GPS devices and assign drivers' },
            { route: 'drivers', perm: 'FLEET_VIEW', label: 'Drivers', icon: 'users', title: 'Drivers', subtitle: 'Driver records, licences and vehicle assignments' },
            { route: 'trips', perm: 'FLEET_VIEW', label: 'Trips', icon: 'route', title: 'Trips', subtitle: 'Plan, dispatch and complete trips' },
            { route: 'maintenance', perm: 'FLEET_VIEW', label: 'Maintenance', icon: 'wrench', title: 'Maintenance', subtitle: 'Service schedule, history and costs' },
            { route: 'documents', perm: 'FLEET_VIEW', label: 'Documents', icon: 'folder-open', title: 'Documents', subtitle: 'RC, insurance, fitness, PUC, permits, road tax and licences with expiry reminders' },
        ],
    },
    {
        label: 'Finance',
        items: [
            { route: 'fuel', perm: 'FINANCE_VIEW', label: 'Fuel', icon: 'fuel', title: 'Fuel Management', subtitle: 'Fill-ups, consumption and mileage' },
            { route: 'expenses', perm: 'FINANCE_VIEW', label: 'Expenses', icon: 'receipt', title: 'Expenses', subtitle: 'Tolls, repairs, insurance, permits and other costs' },
            { route: 'profitability', perm: 'FINANCE_VIEW', label: 'Trip Profitability', icon: 'indian-rupee', title: 'Trip Profitability', subtitle: 'Revenue, costs and profit per trip and per vehicle' },
        ],
    },
    {
        label: 'Analytics',
        items: [
            { route: 'reports', perm: 'REPORTS_VIEW', label: 'Reports', icon: 'chart-column', title: 'Reports', subtitle: 'Fleet, GPS, driver, maintenance, finance and document reports with CSV export and printing' },
        ],
    },
    {
        label: 'Administration',
        items: [
            { route: 'settings', label: 'Settings', icon: 'settings', title: 'Settings', subtitle: 'Company, users, subscription, GPS integration, audit log and your account' },
        ],
    },
];

/**
 * Pages reached from another page rather than the sidebar. `parent` is highlighted in the sidebar and shown
 * in the breadcrumbs.
 */
export const SUB_PAGES = {
    vehicle: { parent: 'vehicles', title: 'Vehicle', subtitle: 'Everything about one vehicle' },
    driver: { parent: 'drivers', title: 'Driver', subtitle: 'Everything about one driver' },
    'gps-connect': { parent: 'gps-devices', title: 'Connect GPS device', subtitle: 'Register a tracker or phone and verify that it sends GPS data' },
    'gps-device': { parent: 'gps-devices', title: 'Device details', subtitle: 'Connection, configuration and history of a GPS device' },
};

/** GPS device wizard and status polling. */
export const GPS = {
    /** How often the connection check runs while the verification step is open. */
    verifyPollMs: 5000,
    /** Device types offered in the connect wizard. */
    deviceTypes: [
        { value: 'TRACKER', label: 'Physical GPS tracker', icon: 'cpu', text: 'A tracker installed in the vehicle (Teltonika, Concox, Queclink, Meitrack, Suntech and other Traccar-supported devices). Identified by its IMEI.' },
        { value: 'ANDROID', label: 'Android phone', icon: 'smartphone', text: "The driver's Android phone with the free Traccar Client app. Good for trials and small fleets." },
        { value: 'IPHONE', label: 'iPhone', icon: 'tablet-smartphone', text: "The driver's iPhone with the free Traccar Client app from the App Store." },
    ],
};

/** Status → badge tone. Tones map to .badge.success / .warning / .error / .info / .primary / .violet in components.css. */
export const STATUS_TONES = {
    // live GPS
    MOVING: 'success', PARKED: 'warning', IDLING: 'info', OFFLINE: 'error', UNKNOWN: '', NO_GPS: 'violet',
    // GPS devices
    ONLINE: 'success', CONNECTED: 'success', AWAITING_DATA: 'info', PENDING: 'warning', MISSING: 'error', DISCOVERED: 'violet',
    TRACKER: '', ANDROID: '', IPHONE: '',
    // records
    ACTIVE: 'success', INACTIVE: '', IN_MAINTENANCE: 'warning', ON_LEAVE: 'info',
    PLANNED: 'info', IN_PROGRESS: 'primary', COMPLETED: 'success', CANCELLED: '',
    SCHEDULED: 'info', OVERDUE: 'error', EXPIRED: 'error', DUE_SOON: 'warning', VALID: 'success', RENEWED: '', ARCHIVED: '',
};

export const STATUS_LABELS = {
    NO_GPS: 'No GPS', IN_PROGRESS: 'In progress', DUE_SOON: 'Due soon', NO_EXPIRY: 'No expiry', BANK_TRANSFER: 'Bank transfer',
    FUEL_CARD: 'Fuel card', DRIVER_ADVANCE: 'Driver advance', UPI: 'UPI', RC: 'RC', PUC: 'PUC', ROAD_TAX: 'Road tax',
    AWAITING_DATA: 'Awaiting data', PENDING: 'Not registered', DISCOVERED: 'Found on server', MISSING: 'Missing on server',
    TRACKER: 'GPS tracker', ANDROID: 'Android', IPHONE: 'iPhone',
};

/** Accent presets offered in Settings → Appearance. */
export const ACCENT_PRESETS = ['#2563EB', '#4F46E5', '#7C3AED', '#0891B2', '#0F766E', '#15803D', '#EA580C', '#DB2777'];
