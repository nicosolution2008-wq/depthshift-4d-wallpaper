document.addEventListener("DOMContentLoaded", () => {
  // Interactive 3D tilt on hero phone mockup
  const frame = document.getElementById("phoneFrame");
  if (frame) {
    window.addEventListener("mousemove", (e) => {
      const x = (e.clientX / window.innerWidth - 0.5) * 18;
      const y = (e.clientY / window.innerHeight - 0.5) * -18;
      frame.style.transform = `rotateY(${x.toFixed(2)}deg) rotateX(${y.toFixed(2)}deg)`;
    });
  }

  // Category filter buttons for the 10 curated visuals
  const buttons = document.querySelectorAll(".filter-btn");
  const cards = document.querySelectorAll(".visual-card");
  buttons.forEach((btn) => {
    btn.addEventListener("click", () => {
      buttons.forEach((b) => b.classList.remove("active"));
      btn.classList.add("active");
      const category = btn.getAttribute("data-filter");
      cards.forEach((card) => {
        const cardCat = card.getAttribute("data-category");
        const visible = category === "all" || cardCat === category;
        card.style.display = visible ? "block" : "none";
      });
    });
  });
});
