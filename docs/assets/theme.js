// Site-wide light/dark theme. Loaded in <head> so the right theme is set before first paint.
// Starts from the visitor's system setting; a click on the nav switch is remembered.
(function () {
    var root = document.documentElement;
    var saved = null;
    try { saved = localStorage.getItem('theme'); } catch (e) {}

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

    apply(saved || (matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'));

    document.addEventListener('DOMContentLoaded', function () {
        apply(root.dataset.theme);
        document.querySelector('.theme-toggle').addEventListener('click', function () {
            var next = root.dataset.theme === 'dark' ? 'light' : 'dark';
            try { localStorage.setItem('theme', next); } catch (e) {}
            apply(next);
        });
    });
})();
