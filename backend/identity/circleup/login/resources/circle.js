const welcome = document.getElementById("welcome");
if (welcome && location.pathname.endsWith("/protocol/openid-connect/auth")) {
  function showScreen() {
    const showWelcome = location.hash !== "#signin";
    document.body.classList.toggle("welcome", showWelcome);
    if (!showWelcome) document.getElementById("username")?.focus();
  }
  addEventListener("hashchange", showScreen);
  showScreen();
}
for (const button of document.querySelectorAll("[data-unavailable]")) {
  button.addEventListener("click", () => {
    document.querySelector(".providers [role=status]").textContent =
      button.dataset.unavailable +
      " sign-in hasn’t been configured yet. Please use your username and password.";
  });
}
