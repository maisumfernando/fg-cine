// FG Cine — só o essencial: entrada suave das seções ao rolar e o botão de copiar o SHA-256.
document.documentElement.classList.remove("sem-js");

const surgir = document.querySelectorAll(".surgir");
if ("IntersectionObserver" in window && !matchMedia("(prefers-reduced-motion: reduce)").matches) {
  const obs = new IntersectionObserver((entradas) => {
    for (const e of entradas) if (e.isIntersecting) { e.target.classList.add("visivel"); obs.unobserve(e.target); }
  }, { rootMargin: "0px 0px -8% 0px", threshold: 0.08 });
  surgir.forEach((el) => obs.observe(el));
} else {
  surgir.forEach((el) => el.classList.add("visivel"));
}

document.querySelectorAll("[data-copiar]").forEach((botao) => {
  botao.addEventListener("click", async () => {
    const texto = document.getElementById(botao.dataset.copiar).textContent.replace(/^SHA-256\s+/, "").trim();
    try {
      await navigator.clipboard.writeText(texto);
      botao.textContent = "Copiado";
    } catch {
      botao.textContent = "Selecione e copie";
    }
    setTimeout(() => (botao.textContent = "Copiar"), 2000);
  });
});
