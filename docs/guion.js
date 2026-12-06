// Suricata Family — Interacciones de la maqueta de app y selector de despliegue Cloudflare
(function () {
  const miembros = {
    tu: {
      nombre: "Tú (Carlos)",
      meta: "En línea · ±8 m · hace 4 s",
    },
    ana: {
      nombre: "Ana (Admin)",
      meta: "En línea · ±12 m · hace 11 s",
    },
    leo: {
      nombre: "Leo",
      meta: "En línea · ±18 m · hace 22 s",
    },
  };

  // Pestañas del teléfono interactivo (Mapa / Conexión / Ajustes)
  const tabs = document.querySelectorAll(".app-tab");
  const vistas = document.querySelectorAll(".app-vista");
  tabs.forEach((btn) => {
    btn.addEventListener("click", () => {
      const target = btn.getAttribute("data-vista");
      tabs.forEach((t) => t.classList.toggle("activa", t === btn));
      vistas.forEach((v) => v.classList.toggle("activa", v.id === target));
    });
  });

  // Selección de miembro en el mapa simulado (pines y chips)
  const pines = document.querySelectorAll(".pin[data-miembro]");
  const chips = document.querySelectorAll(".chip[data-miembro]");
  const elNombre = document.getElementById("simNombre");
  const elMeta = document.getElementById("simMeta");

  function seleccionarMiembro(id) {
    const info = miembros[id];
    if (!info) return;
    pines.forEach((p) => p.classList.toggle("seleccionado", p.getAttribute("data-miembro") === id));
    chips.forEach((c) => c.classList.toggle("activo", c.getAttribute("data-miembro") === id));
    if (elNombre) elNombre.textContent = info.nombre;
    if (elMeta) elMeta.textContent = info.meta;
  }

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
      cfTabs.forEach((t) => {
        const activo = t === btn;
        t.classList.toggle("activa", activo);
        t.setAttribute("aria-selected", activo ? "true" : "false");
      });
      cfPaneles.forEach((p) => p.classList.toggle("activo", p.id === target));
    });
  });
})();
