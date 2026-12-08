(ns easy-cv.core.style-tokens
  "Pure .cljc single source of truth for CV color palettes and style tokens.")

(def color-palettes
  "Curated one-click CV color schemes for headers, headings, and chips."
  {:indigo-material
   {:header-bg "#eef2ff" :header-fg "#1e1b4b" :accent "#3730a3"
    :chip-bg "#e0e7ff" :chip-fg "#312e81" :chip-border "#a5b4fc"
    :sheet-bg "#ffffff"}
   :zenburn
   {:header-bg "#3f3f3f" :header-fg "#f0dfaf" :accent "#8c5353"
    :chip-bg "#4f4f4f" :chip-fg "#efdcbc" :chip-border "#6f6f6f"
    :sheet-bg "#faf8f2"}
   :emerald-sage
   {:header-bg "#ecfdf5" :header-fg "#064e3b" :accent "#047857"
    :chip-bg "#d1fae5" :chip-fg "#065f46" :chip-border "#6ee7b7"
    :sheet-bg "#ffffff"}
   :nord-frost
   {:header-bg "#2e3440" :header-fg "#eceff4" :accent "#5e81ac"
    :chip-bg "#e5e9f0" :chip-fg "#2e3440" :chip-border "#88c0d0"
    :sheet-bg "#f8fafc"}
   :terracotta
   {:header-bg "#fff7ed" :header-fg "#7c2d12" :accent "#c2410c"
    :chip-bg "#ffedd5" :chip-fg "#9a3412" :chip-border "#fdba74"
    :sheet-bg "#fffbf7"}
   :monochrome
   {:header-bg "#18181b" :header-fg "#fafafa" :accent "#27272a"
    :chip-bg "#f4f4f5" :chip-fg "#18181b" :chip-border "#d4d4d8"
    :sheet-bg "#ffffff"}})

(def design->colors
  "Pure hex color map matching each visual CV design preset."
  {:academic
   {:sheet-bg "#ffffff" :text "#1c1917" :muted "#57534e" :item-title "#1c1917"
    :header-fg "#0c0a09" :accent "#292524"
    :chip-bg "#f5f5f4" :chip-fg "#292524" :chip-border "#d6d3d1"}
   :minimal
   {:sheet-bg "#ffffff" :text "#171717" :muted "#737373" :item-title "#171717"
    :header-fg "#0a0a0a" :accent "#525252"
    :chip-bg "#f5f5f5" :chip-fg "#404040" :chip-border "#e5e5e5"}
   :modern
   {:sheet-bg "#ffffff" :text "#0f172a" :muted "#64748b" :item-title "#0f172a"
    :header-fg "#020617" :accent "#3730a3" :top-border "#4f46e5"
    :chip-bg "#eef2ff" :chip-fg "#3730a3" :chip-border "#c7d2fe"}
   :classic
   {:sheet-bg "#ffffff" :text "#111827" :muted "#4b5563" :item-title "#111827"
    :header-fg "#030712" :accent "#111827"
    :chip-bg "#f3f4f6" :chip-fg "#1f2937" :chip-border "#d1d5db"}
   :material-tonal
   {:sheet-bg "#f8fafc" :text "#0f172a" :muted "#475569" :item-title "#0f172a"
    :header-bg "#eef2ff" :header-fg "#1e1b4b" :accent "#3730a3"
    :chip-bg "#e0e7ff" :chip-fg "#312e81" :chip-border "#c7d2fe"}
   :zenburn-cv
   {:sheet-bg "#3f3f3f" :text "#dcdccc" :muted "#9fc59f" :item-title "#efdcbc"
    :header-fg "#f0dfaf" :accent "#dfaf8f"
    :chip-bg "#4f4f4f" :chip-fg "#cc9393" :chip-border "#6f6f6f"}
   :nordic-slate
   {:sheet-bg "#f8fafc" :text "#0f172a" :muted "#475569" :item-title "#0f172a"
    :header-fg "#0f172a" :accent "#0c4a6e"
    :chip-bg "#e0f2fe" :chip-fg "#0c4a6e" :chip-border "#bae6fd"}
   :swiss-editorial
   {:sheet-bg "#ffffff" :text "#0a0a0a" :muted "#525252" :item-title "#0a0a0a"
    :header-fg "#0a0a0a" :accent "#b91c1c" :top-border "#dc2626"
    :chip-bg "#0a0a0a" :chip-fg "#ffffff" :chip-border "#0a0a0a"}})

(def design-aliases
  "Legacy and alias design keywords mapped to canonical design presets."
  {:modern-minimal :modern
   :swiss-grid :modern
   :academic-classic :academic
   :executive-serif :classic
   :compact-ats :minimal
   :nordic :nordic-slate
   :solarized :academic})

(def default-cv-colors
  "Fallback hex color tokens when no palette or design preset applies."
  {:sheet-bg "#ffffff"
   :text "#0f172a"
   :muted "#475569"
   :item-title "#0f172a"
   :header-fg "#0f172a"
   :accent "#1e3a8a"
   :chip-bg "#f1f5f9"
   :chip-fg "#1e293b"
   :chip-border "#cbd5e1"})

(def chip-radii
  "Border-radius tokens per chip style for CSS and React-PDF."
  {:pill {:css "9999px" :pdf 10}
   :tonal {:css "8px" :pdf 6}
   :outlined {:css "6px" :pdf 4}
   :squared {:css "0px" :pdf 0}
   :zenburn {:css "4px" :pdf 3}})

(defn resolve-cv-colors
  "Resolve palette, design/theme preset, and custom hex color overrides."
  [{:keys [palette design theme colors]}]
  (let [design-key (or design theme)
        canonical-design (get design-aliases design-key design-key)
        preset (or (and palette (get color-palettes palette))
                   (get design->colors canonical-design))
        base (merge default-cv-colors preset)
        valid-colors (into {} (filter #(string? (val %))) colors)]
    (merge base valid-colors)))
