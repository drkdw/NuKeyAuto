// Site-wide light/dark theme. Loaded in <head> so the right theme is set before first paint.
// Follows the visitor's system setting; a click on the nav switch that differs from it is remembered.
(function () {
    var KEY = 'nukeyauto-theme';
    var root = document.documentElement;
    var system = matchMedia('(prefers-color-scheme: dark)');
    var saved = null;

    function valid(theme) { return theme === 'light' || theme === 'dark' ? theme : null; }
    function systemTheme() { return system.matches ? 'dark' : 'light'; }

    try {
        saved = valid(localStorage.getItem(KEY));
        // Move a choice stored under the old, generic key.
        var old = valid(localStorage.getItem('theme'));
        if (old) {
            if (!saved) localStorage.setItem(KEY, saved = old);
            localStorage.removeItem('theme');
        }
    } catch (e) {}

    function apply(theme) {
        root.dataset.theme = theme;
        var button = document.querySelector('.theme-toggle');
        if (button) {
            var dark = theme === 'dark';
            button.setAttribute('aria-pressed', dark ? 'true' : 'false');
        }
        // Only the phone screenshot that matches the theme is announced to screen readers.
        document.querySelectorAll('.shot-light, .shot-dark').forEach(function (img) {
            img.setAttribute('aria-hidden', img.classList.contains('shot-' + theme) ? 'false' : 'true');
        });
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
