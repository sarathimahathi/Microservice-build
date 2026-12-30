<#-- Keep the built-in Keycloak forms, validation, session checks and password controls. -->
<#macro content>
  <#if pageId == "login" || pageId == "register">
    <#assign signup = pageId == "register">
    <#if !signup && client.clientId == "circle-web" && !message?? && !usernameHidden?? && realm.registrationAllowed>
      <section id="welcome">
        <span class="mark" aria-hidden="true"></span>
        <h1>Welcome to LooPzyy</h1>
        <a class="primary" href="#signin">Sign in</a>
        <a class="create" href="${url.registrationUrl}">Create account</a>
      </section>
    </#if>
    <header class="intro">
      <div class="mark brand" role="img" aria-label="LooPzyy"></div>
      <h1><#if signup>Create your account<#else>Welcome back</#if></h1>
      <nav aria-label="Account">
        <#if signup>
          <a href="${url.loginUrl}#signin">Login</a><span aria-current="page">Sign up</span>
        <#else>
          <span aria-current="page">Login</span>
          <#if realm.registrationAllowed && !registrationDisabled??><a href="${url.registrationUrl}">Sign up</a></#if>
        </#if>
      </nav>
    </header>
    <div class="providers">
      <#assign href = "">
      <#if social?? && social.providers??>
        <#list social.providers as provider>
          <#if provider.alias == "google"><#assign href = provider.loginUrl></#if>
        </#list>
      </#if>
      <#if href?has_content>
        <a class="provider google" href="${href}">Continue with Google</a>
      <#else>
        <button type="button" class="provider google" data-unavailable="Google">Continue with Google</button>
      </#if>
      <p role="status"></p>
    </div>
    <script src="${url.resourcesPath}/circle.js"></script>
    <#if client.clientId == "circle-web">
      <script src="${url.resourcesPath}/install.js"></script>
    </#if>
  </#if>
</#macro>
