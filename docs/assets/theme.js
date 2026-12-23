// Site-wide light/dark theme. Loaded in <head> so the right theme is set before first paint.
// Follows the visitor's system setting; a click on the nav switch that differs from it is remembered.
(function () {
    var KEY = 'nukeyauto-theme';
    var root = document.documentElement;
    var system = matchMedia('(prefers-color-scheme: dark)');
    var saved = null;

    function systemTheme() { return system.matches ? 'dark' : 'light'; }

    try { saved = localStorage.getItem(KEY); } catch (e) {}
    if (saved !== 'light' && saved !== 'dark') saved = null;

    function apply(theme) {
        root.dataset.theme = theme;
        var button = document.querySelector('.theme-toggle');
        if (button) button.setAttribute('aria-pressed', theme === 'dark');
    }

    apply(saved || systemTheme());
    system.addEventListener('change', function () { if (!saved) apply(systemTheme()); });

    document.addEventListener('DOMContentLoaded', function () {
        apply(root.dataset.theme);
        document.querySelector('.theme-toggle').addEventListener('click', function () {
            var next = root.dataset.theme === 'dark' ? 'light' : 'dark';
            // Back to the system theme: forget the choice, so the site follows the system again.
            saved = next === systemTheme() ? null : next;
            apply(next);
            try {
                if (saved) localStorage.setItem(KEY, saved);
                else localStorage.removeItem(KEY);
            } catch (e) {}
        });
    });
})();
