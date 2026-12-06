// Suricata Family — Multi-idioma en vivo, maqueta interactiva y selector de despliegue Cloudflare
(function () {
  const SOPORTADOS = ["es", "en", "pt", "fr"];
  const CLAVE_STORAGE = "suricata_web_lang";
  const diccionarios = window.SURICATA_I18N || {};

  let idiomaActual = "es";
  let miembroActual = "tu";

  function normalizarIdioma(codigo) {
    if (!codigo || typeof codigo !== "string") return null;
    const base = codigo.trim().toLowerCase().split(/[-_]/)[0];
    return SOPORTADOS.includes(base) ? base : null;
  }

  function detectarIdiomaInicial() {
    try {
      const params = new URLSearchParams(window.location.search);
      const porUrl = normalizarIdioma(params.get("lang"));
      if (porUrl) return porUrl;
    } catch (_) {}

    try {
      const guardado = normalizarIdioma(window.localStorage.getItem(CLAVE_STORAGE));
      if (guardado) return guardado;
    } catch (_) {}

    const langs = Array.isArray(navigator.languages) && navigator.languages.length
      ? navigator.languages
      : [navigator.language || "es"];
    for (const l of langs) {
      const norm = normalizarIdioma(l);
      if (norm) return norm;
    }
    return "es";
  }

  function t(clave) {
    const dict = diccionarios[idiomaActual] || diccionarios.es || {};
    if (clave in dict) return dict[clave];
    const fallback = diccionarios.es || {};
    return clave in fallback ? fallback[clave] : "";
  }

  function obtenerInfoMiembro(id) {
    if (id === "ana") {
      return { nombre: t("mock_pin_ana"), meta: t("mock_meta_ana") };
    }
    if (id === "leo") {
      return { nombre: t("mock_pin_leo"), meta: t("mock_meta_leo") };
    }
    return { nombre: t("mock_pin_you"), meta: t("mock_meta_you") };
  }

  // Elementos del teléfono interactivo
  const tabs = document.querySelectorAll(".app-tab");
  const vistas = document.querySelectorAll(".app-vista");
  const pines = document.querySelectorAll(".pin[data-miembro]");
  const chips = document.querySelectorAll(".chip[data-miembro]");
  const elNombre = document.getElementById("simNombre");
  const elMeta = document.getElementById("simMeta");

  function seleccionarMiembro(id) {
    miembroActual = id || "tu";
    const info = obtenerInfoMiembro(miembroActual);
    pines.forEach((p) => p.classList.toggle("seleccionado", p.getAttribute("data-miembro") === miembroActual));
    chips.forEach((c) => c.classList.toggle("activo", c.getAttribute("data-miembro") === miembroActual));
    if (elNombre) elNombre.textContent = info.nombre;
    if (elMeta) elMeta.textContent = info.meta;
  }

  tabs.forEach((btn) => {
    btn.addEventListener("click", () => {
      const target = btn.getAttribute("data-vista");
      tabs.forEach((tBtn) => tBtn.classList.toggle("activa", tBtn === btn));
      vistas.forEach((v) => v.classList.toggle("activa", v.id === target));
    });
  });

  pines.forEach((p) => {
    p.addEventListener("click", () => seleccionarMiembro(p.getAttribute("data-miembro")));
  });
  chips.forEach((c) => {
    c.addEventListener("click", () => seleccionarMiembro(c.getAttribute("data-miembro")));
  });

  // Pestañas del bloque de despliegue en Cloudflare
  const cfTabs = document.querySelectorAll(".cf-tab");
  const cfPaneles = document.querySelectorAll(".cf-panel");
  cfTabs.forEach((btn) => {
    btn.addEventListener("click", () => {
      const target = btn.getAttribute("data-cf");
      cfTabs.forEach((tBtn) => {
        const activo = tBtn === btn;
        tBtn.classList.toggle("activa", activo);
        tBtn.setAttribute("aria-selected", activo ? "true" : "false");
      });
      cfPaneles.forEach((p) => p.classList.toggle("activo", p.id === target));
    });
  });

  // Selector de idioma (menú en cabecera + chips rápidos en el pie)
  const langSwitch = document.getElementById("langSwitch");
  const btnIdioma = document.getElementById("btnIdioma");
  const langMenu = document.getElementById("langMenu");
  const langCodigoActual = document.getElementById("langCodigoActual");
  const botonesIdioma = document.querySelectorAll("[data-lang]");

  function abrirMenuIdioma(abrir) {
    if (!btnIdioma || !langMenu) return;
    btnIdioma.setAttribute("aria-expanded", abrir ? "true" : "false");
    langMenu.hidden = !abrir;
  }

  function aplicarIdioma(codigo, guardar) {
    const norm = normalizarIdioma(codigo) || "es";
    idiomaActual = norm;

    document.documentElement.lang = norm;
    const titulo = t("meta_title");
    if (titulo) document.title = titulo;
    const metaDesc = document.querySelector('meta[name="description"]');
    if (metaDesc && t("meta_desc")) {
      metaDesc.setAttribute("content", t("meta_desc"));
    }

    document.querySelectorAll("[data-i18n]").forEach((el) => {
      const val = t(el.getAttribute("data-i18n"));
      if (val) el.textContent = val;
    });

    document.querySelectorAll("[data-i18n-html]").forEach((el) => {
      const val = t(el.getAttribute("data-i18n-html"));
      if (val) el.innerHTML = val;
    });

    document.querySelectorAll("[data-i18n-aria]").forEach((el) => {
      const val = t(el.getAttribute("data-i18n-aria"));
      if (val) el.setAttribute("aria-label", val);
    });

    if (langCodigoActual) {
      langCodigoActual.textContent = norm.toUpperCase();
    }

    botonesIdioma.forEach((btn) => {
      const activo = btn.getAttribute("data-lang") === norm;
      btn.classList.toggle("activa", activo);
      if (btn.getAttribute("role") === "menuitemradio") {
        btn.setAttribute("aria-checked", activo ? "true" : "false");
      }
    });

    seleccionarMiembro(miembroActual);

    if (guardar) {
      try {
        window.localStorage.setItem(CLAVE_STORAGE, norm);
      } catch (_) {}
      try {
        const url = new URL(window.location.href);
        url.searchParams.set("lang", norm);
        window.history.replaceState({}, "", url.toString());
      } catch (_) {}
    }
  }

  if (btnIdioma && langMenu) {
    btnIdioma.addEventListener("click", (ev) => {
      ev.stopPropagation();
      abrirMenuIdioma(langMenu.hidden);
    });

    document.addEventListener("click", (ev) => {
      if (!langMenu.hidden && langSwitch && !langSwitch.contains(ev.target)) {
        abrirMenuIdioma(false);
      }
    });

    document.addEventListener("keydown", (ev) => {
      if (ev.key === "Escape" && !langMenu.hidden) {
        abrirMenuIdioma(false);
        btnIdioma.focus();
      }
    });
  }

  botonesIdioma.forEach((btn) => {
    btn.addEventListener("click", () => {
      aplicarIdioma(btn.getAttribute("data-lang"), true);
      abrirMenuIdioma(false);
    });
  });

  // Inicializar con idioma por URL, guardado o navegador
  aplicarIdioma(detectarIdiomaInicial(), false);
})();
