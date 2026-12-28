/* ShipRule Engine v2.0.0 — Self-contained theme toggle & stale-preview guard (strict CSP compliant) */
(() => {
    const STORAGE_KEY = "shiprule-theme";
    const root = document.documentElement;

    function readSavedTheme() {
        try {
            const value = localStorage.getItem(STORAGE_KEY);
            return value === "dark" || value === "light" ? value : null;
        } catch {
            return null;
        }
    }

    function writeSavedTheme(theme) {
        try {
            localStorage.setItem(STORAGE_KEY, theme);
        } catch {
            // Continue switching theme in-memory even if browser storage is restricted.
        }
    }

    const saved = readSavedTheme();
    const systemDark = typeof window.matchMedia === "function"
            && window.matchMedia("(prefers-color-scheme: dark)").matches;
    root.dataset.theme = saved || (systemDark ? "dark" : "light");

    document.addEventListener("DOMContentLoaded", () => {
        const toggleButton = document.querySelector("[data-theme-toggle]");
        if (toggleButton) {
            const labelNode = toggleButton.querySelector("[data-theme-label]");
            const syncButton = () => {
                const isDark = root.dataset.theme === "dark";
                toggleButton.setAttribute("aria-pressed", String(isDark));
                toggleButton.setAttribute("aria-label", "Dark mode");
                if (labelNode) {
                    labelNode.textContent = isDark ? "Light" : "Dark";
                }
            };

            toggleButton.addEventListener("click", () => {
                root.dataset.theme = root.dataset.theme === "dark" ? "light" : "dark";
                writeSavedTheme(root.dataset.theme);
                syncButton();
            });
            syncButton();
        }

        // Visual stale-preview guard when clerk edits ANY shipment field (including rawIntakeText) after analysis.
        const intakeForm = document.querySelector("[data-intake-form]");
        const matrixSection = document.querySelector("[data-comparison-matrix]");
        const staleBanner = document.querySelector("[data-stale-preview-banner]");
        if (intakeForm) {
            const watchedIds = [
                "rawIntakeText",
                "originZip",
                "destinationZip",
                "weightOz",
                "lengthIn",
                "widthIn",
                "heightIn",
                "contentsDescription"
            ];
            const markStale = () => {
                if (staleBanner) {
                    staleBanner.classList.remove("is-hidden");
                }
                if (matrixSection) {
                    matrixSection.classList.add("matrix-stale");
                }
                document.querySelectorAll("[data-snapshot-action]").forEach((btn) => {
                    btn.setAttribute("disabled", "disabled");
                });
            };
            watchedIds.forEach((id) => {
                const el = document.getElementById(id);
                if (el) {
                    el.addEventListener("input", markStale, { once: true });
                }
            });
        }
    });
})();
