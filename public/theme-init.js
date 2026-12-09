(() => {
  const LIGHT_THEMES = new Set([
    "light",
    "paper",
    "nord-light",
    "solarized-light",
    "gruvbox-light",
  ]);
  const DARK_THEMES = new Set([
    "dark",
    "zenburn",
    "nord",
    "solarized-dark",
    "material-ui",
    "zerodark",
    "gruvbox",
    "catppuccin",
    "dracula",
    "tokyo-night",
    "monokai",
    "one-dark",
  ]);

  let scheme = "light dark";
  try {
    const raw = window.localStorage.getItem("easy-cv/theme");
    const theme = typeof raw === "string" ? raw.trim().replace(/^:/, "") : "";
    if (LIGHT_THEMES.has(theme)) {
      scheme = "light";
    } else if (DARK_THEMES.has(theme)) {
      scheme = "dark";
    }
  } catch {
    // Ignore storage access failures (private mode / restricted contexts).
  }

  const meta = document.querySelector('meta[name="color-scheme"]');
  if (meta) {
    meta.setAttribute("content", scheme);
  }
  document.documentElement.style.colorScheme = scheme;
})();
