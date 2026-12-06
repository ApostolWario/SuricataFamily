// Suricata Family — Multi-idioma en vivo, capturas interactivas, lightbox y selector Cloudflare
(function () {
  const SOPORTADOS = ["es", "en", "pt", "fr"];
  const CLAVE_STORAGE = "suricata_web_lang";
  const diccionarios = window.SURICATA_I18N || {};

  const CAPTURAS = [
    { src: "img/capturas/mapa.jpg", tituloKey: "shot1_t", descKey: "shot1_p" },
    { src: "img/capturas/popup-qr.jpg", tituloKey: "shot2_t", descKey: "shot2_p" },
    { src: "img/capturas/conexion-resumen.jpg", tituloKey: "shot3_t", descKey: "shot3_p" },
    { src: "img/capturas/conexion.jpg", tituloKey: "shot4_t", descKey: "shot4_p" },
    { src: "img/capturas/chat.jpg", tituloKey: "shot5_t", descKey: "shot5_p" },
    { src: "img/capturas/ajustes-1.jpg", tituloKey: "shot6_t", descKey: "shot6_p" },
    { src: "img/capturas/ajustes-2.jpg", tituloKey: "shot7_t", descKey: "shot7_p" },
    { src: "img/capturas/splash.jpg", tituloKey: "shot8_t", descKey: "shot8_p" },
  ];

  let idiomaActual = "es";
  let heroShotActual = 0;
  let lightboxIndice = 0;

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

  // Vista previa interactiva de capturas en la portada
  const heroShotImg = document.getElementById("heroShotImg");
  const heroShotBtn = document.getElementById("heroShotBtn");
  const heroTabs = document.querySelectorAll("[data-hero-shot]");

  function seleccionarHeroShot(idx, animar) {
    const seguro = ((idx % CAPTURAS.length) + CAPTURAS.length) % CAPTURAS.length;
    heroShotActual = seguro;
    const item = CAPTURAS[seguro];

    heroTabs.forEach((btn) => {
      const activo = Number(btn.getAttribute("data-hero-shot")) === seguro;
      btn.classList.toggle("activa", activo);
      btn.setAttribute("aria-selected", activo ? "true" : "false");
    });

    if (!heroShotImg || !item) return;
    const altTxt = t(item.tituloKey) || "Suricata Family";
    if (!animar) {
      heroShotImg.src = item.src;
      heroShotImg.alt = altTxt;
      return;
    }
    heroShotImg.classList.add("cambiando");
    window.setTimeout(() => {
      heroShotImg.src = item.src;
      heroShotImg.alt = altTxt;
      heroShotImg.classList.remove("cambiando");
    }, 110);
  }

  heroTabs.forEach((btn) => {
    btn.addEventListener("click", () => {
      seleccionarHeroShot(Number(btn.getAttribute("data-hero-shot")), true);
    });
  });

  // Visor ampliado (Lightbox)
  const lightbox = document.getElementById("lightbox");
  const lbImg = document.getElementById("lbImg");
  const lbTitulo = document.getElementById("lbTitulo");
  const lbDesc = document.getElementById("lbDesc");
  const lbContador = document.getElementById("lbContador");
  const lbCerrar = document.getElementById("lbCerrar");
  const lbPrev = document.getElementById("lbPrev");
  const lbNext = document.getElementById("lbNext");

  function renderLightbox() {
    const item = CAPTURAS[lightboxIndice];
    if (!item) return;
    if (lbImg) {
      lbImg.src = item.src;
      lbImg.alt = t(item.tituloKey) || "Suricata Family";
    }
    if (lbTitulo) lbTitulo.textContent = t(item.tituloKey);
    if (lbDesc) lbDesc.textContent = t(item.descKey);
    if (lbContador) lbContador.textContent = (lightboxIndice + 1) + " / " + CAPTURAS.length;
  }

  function abrirLightbox(idx) {
    if (!lightbox) return;
    lightboxIndice = ((idx % CAPTURAS.length) + CAPTURAS.length) % CAPTURAS.length;
    renderLightbox();
    lightbox.hidden = false;
    document.body.style.overflow = "hidden";
    if (lbCerrar) lbCerrar.focus();
  }

  function cerrarLightbox() {
    if (!lightbox || lightbox.hidden) return;
    lightbox.hidden = true;
    document.body.style.overflow = "";
  }

  if (heroShotBtn) {
    heroShotBtn.addEventListener("click", () => abrirLightbox(heroShotActual));
  }

  document.querySelectorAll("[data-shot-index]").forEach((card) => {
    card.addEventListener("click", () => {
      abrirLightbox(Number(card.getAttribute("data-shot-index")));
    });
  });

  if (lbCerrar) lbCerrar.addEventListener("click", cerrarLightbox);
  if (lbPrev) {
    lbPrev.addEventListener("click", () => {
      lightboxIndice = (lightboxIndice - 1 + CAPTURAS.length) % CAPTURAS.length;
      renderLightbox();
    });
  }
  if (lbNext) {
    lbNext.addEventListener("click", () => {
      lightboxIndice = (lightboxIndice + 1) % CAPTURAS.length;
      renderLightbox();
    });
  }
  document.querySelectorAll("[data-lightbox-close]").forEach((el) => {
    el.addEventListener("click", cerrarLightbox);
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

    seleccionarHeroShot(heroShotActual, false);
    if (lightbox && !lightbox.hidden) {
      renderLightbox();
    }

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
  }

  document.addEventListener("keydown", (ev) => {
    if (ev.key === "Escape") {
      if (lightbox && !lightbox.hidden) {
        cerrarLightbox();
        return;
      }
      if (langMenu && !langMenu.hidden) {
        abrirMenuIdioma(false);
        if (btnIdioma) btnIdioma.focus();
      }
    } else if (lightbox && !lightbox.hidden) {
      if (ev.key === "ArrowLeft") {
        lightboxIndice = (lightboxIndice - 1 + CAPTURAS.length) % CAPTURAS.length;
        renderLightbox();
      } else if (ev.key === "ArrowRight") {
        lightboxIndice = (lightboxIndice + 1) % CAPTURAS.length;
        renderLightbox();
      }
    }
  });

  botonesIdioma.forEach((btn) => {
    btn.addEventListener("click", () => {
      aplicarIdioma(btn.getAttribute("data-lang"), true);
      abrirMenuIdioma(false);
    });
  });

  // Inicializar con idioma por URL, guardado o navegador
  aplicarIdioma(detectarIdiomaInicial(), false);
})();
