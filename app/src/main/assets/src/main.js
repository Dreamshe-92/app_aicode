(() => {
  "use strict";

  const CONFIG = Object.freeze({
    name: "深圳市宝安区石岩街道",
    shortName: "石岩",
    latitude: 22.6857611,
    longitude: 113.9316316,
    timeZone: "Asia/Shanghai",
    refreshInterval: 30 * 60 * 1000,
    cacheKey: "daily-display:shiyan-shenzhen:v1"
  });

  const WEATHER_URL = new URL("https://api.open-meteo.com/v1/forecast");
  WEATHER_URL.search = new URLSearchParams({
    latitude: String(CONFIG.latitude),
    longitude: String(CONFIG.longitude),
    current: "temperature_2m,relative_humidity_2m,apparent_temperature,is_day,precipitation,weather_code,wind_speed_10m",
    daily: "weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max",
    timezone: CONFIG.timeZone,
    forecast_days: "5"
  }).toString();

  const elements = {
    clock: document.getElementById("clock"),
    hours: document.getElementById("hours"),
    minutes: document.getElementById("minutes"),
    seconds: document.getElementById("seconds"),
    dateText: document.getElementById("dateText"),
    temperature: document.getElementById("temperature"),
    conditionText: document.getElementById("conditionText"),
    currentWeatherIcon: document.getElementById("currentWeatherIcon"),
    currentDataTime: document.getElementById("currentDataTime"),
    apparentTemperature: document.getElementById("apparentTemperature"),
    humidity: document.getElementById("humidity"),
    windSpeed: document.getElementById("windSpeed"),
    forecastList: document.getElementById("forecastList"),
    lastUpdated: document.getElementById("lastUpdated"),
    statusMessage: document.getElementById("statusMessage"),
    connectionPill: document.getElementById("connectionPill"),
    connectionText: document.getElementById("connectionText"),
    refreshButton: document.getElementById("refreshButton"),
    fullscreenButton: document.getElementById("fullscreenButton")
  };

  const timePartsFormatter = new Intl.DateTimeFormat("zh-CN", {
    timeZone: CONFIG.timeZone,
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
    hourCycle: "h23"
  });

  const dateFormatter = new Intl.DateTimeFormat("zh-CN", {
    timeZone: CONFIG.timeZone,
    year: "numeric",
    month: "long",
    day: "numeric",
    weekday: "long"
  });

  const weekdayFormatter = new Intl.DateTimeFormat("zh-CN", {
    timeZone: CONFIG.timeZone,
    weekday: "short"
  });

  let lastWeatherFetch = 0;
  let isLoading = false;
  let lastTitleMinute = "";
  let wakeLock = null;

  function refreshIcons() {
    if (window.lucide) {
      window.lucide.createIcons({ attrs: { "stroke-width": 1.5 } });
    }
  }

  function setConnection(state, text) {
    elements.connectionPill.dataset.state = state;
    elements.connectionText.textContent = text;
  }

  function setStatus(message) {
    elements.statusMessage.textContent = message;
  }

  function rounded(value, fallback = "--") {
    return Number.isFinite(Number(value)) ? String(Math.round(Number(value))) : fallback;
  }

  function weatherInfo(code, isDay = true) {
    const value = Number(code);
    if (value === 0) return { label: "晴", icon: isDay ? "sun" : "moon", clear: true };
    if (value === 1) return { label: "大部晴朗", icon: isDay ? "sun" : "moon", clear: true };
    if (value === 2) return { label: "局部多云", icon: isDay ? "cloud-sun" : "cloud-moon", clear: true };
    if (value === 3) return { label: "阴", icon: "cloudy", clear: false };
    if ([45, 48].includes(value)) return { label: "雾", icon: "cloud-fog", clear: false };
    if ([51, 53, 55].includes(value)) return { label: "毛毛雨", icon: "cloud-drizzle", clear: false };
    if ([56, 57].includes(value)) return { label: "冻毛毛雨", icon: "cloud-drizzle", clear: false };
    if ([61, 63, 65].includes(value)) return { label: "降雨", icon: "cloud-rain", clear: false };
    if ([66, 67].includes(value)) return { label: "冻雨", icon: "cloud-rain", clear: false };
    if ([71, 73, 75, 77].includes(value)) return { label: "降雪", icon: "cloud-snow", clear: false };
    if ([80, 81, 82].includes(value)) return { label: "阵雨", icon: "cloud-rain", clear: false };
    if ([85, 86].includes(value)) return { label: "阵雪", icon: "cloud-snow", clear: false };
    if ([95, 96, 99].includes(value)) return { label: "雷阵雨", icon: "cloud-lightning", clear: false };
    return { label: "天气未知", icon: "cloud", clear: false };
  }

  function isValidWeather(data) {
    return Boolean(
      data &&
      data.current &&
      Number.isFinite(Number(data.current.temperature_2m)) &&
      data.daily &&
      Array.isArray(data.daily.time) &&
      data.daily.time.length > 0
    );
  }

  function readCache() {
    try {
      const cached = JSON.parse(localStorage.getItem(CONFIG.cacheKey));
      if (cached && isValidWeather(cached.data) && Number.isFinite(cached.fetchedAt)) {
        return cached;
      }
    } catch {
      // A disabled or corrupted cache must not stop the live clock.
    }
    return null;
  }

  function writeCache(data, fetchedAt) {
    try {
      localStorage.setItem(CONFIG.cacheKey, JSON.stringify({ data, fetchedAt }));
    } catch {
      // The display still works when private browsing blocks localStorage.
    }
  }

  function updateClock() {
    const now = new Date();
    const parts = Object.fromEntries(
      timePartsFormatter.formatToParts(now).map((part) => [part.type, part.value])
    );
    elements.hours.textContent = parts.hour;
    elements.minutes.textContent = parts.minute;
    elements.seconds.textContent = parts.second;
    elements.dateText.textContent = dateFormatter.format(now);
    elements.clock.dateTime = now.toISOString();
    elements.clock.setAttribute("aria-label", `深圳时间 ${parts.hour}时${parts.minute}分${parts.second}秒`);

    const titleMinute = `${parts.hour}:${parts.minute}`;
    if (titleMinute !== lastTitleMinute) {
      document.title = `${titleMinute} · 石岩天气`;
      lastTitleMinute = titleMinute;
    }
  }

  function renderForecast(daily) {
    const days = daily.time.slice(0, 5);
    elements.forecastList.innerHTML = days.map((date, index) => {
      const dayDate = new Date(`${date}T12:00:00+08:00`);
      const dayName = index === 0 ? "今天" : weekdayFormatter.format(dayDate);
      const info = weatherInfo(daily.weather_code[index], true);
      const rain = rounded(daily.precipitation_probability_max[index], "—");
      const high = rounded(daily.temperature_2m_max[index]);
      const low = rounded(daily.temperature_2m_min[index]);
      const monthDay = `${Number(date.slice(5, 7))}/${Number(date.slice(8, 10))}`;

      return `
        <article class="forecast-day" aria-label="${dayName}，${info.label}，最低 ${low} 度，最高 ${high} 度，降水概率 ${rain}%">
          <div class="day-info">
            <span class="day-name">${dayName}</span>
            <span class="day-date">${monthDay}</span>
          </div>
          <span class="forecast-icon" title="${info.label}"><i data-lucide="${info.icon}" aria-hidden="true"></i></span>
          <div class="day-temperatures"><span class="day-high">${high}°</span><span class="day-low">${low}°</span></div>
          <span class="rain-chance"><i data-lucide="umbrella" aria-hidden="true"></i>${rain}%</span>
        </article>`;
    }).join("");
  }

  function renderWeather(data, fetchedAt) {
    const current = data.current;
    const info = weatherInfo(current.weather_code, current.is_day !== 0);
    elements.temperature.textContent = rounded(current.temperature_2m);
    elements.conditionText.textContent = info.label;
    elements.currentWeatherIcon.dataset.clear = String(info.clear && current.is_day !== 0);
    elements.currentWeatherIcon.innerHTML = `<i data-lucide="${info.icon}"></i>`;
    elements.currentDataTime.textContent = `数据 ${String(current.time).slice(11, 16)}`;
    elements.apparentTemperature.textContent = `${rounded(current.apparent_temperature)}°`;
    elements.humidity.textContent = `${rounded(current.relative_humidity_2m)}%`;
    elements.windSpeed.textContent = `${rounded(current.wind_speed_10m)} km/h`;
    elements.lastUpdated.textContent = `${String(new Intl.DateTimeFormat("zh-CN", {
      timeZone: CONFIG.timeZone,
      hour: "2-digit",
      minute: "2-digit",
      hourCycle: "h23"
    }).format(new Date(fetchedAt)))} 更新`;
    renderForecast(data.daily);
    refreshIcons();
  }

  function showUnavailable() {
    elements.conditionText.textContent = "天气暂时不可用";
    elements.temperature.textContent = "--";
    elements.currentDataTime.textContent = "等待联网";
    elements.forecastList.innerHTML = '<p class="forecast-placeholder">暂无天气预报，请联网后点击右上角刷新。</p>';
  }

  async function loadWeather() {
    if (isLoading) return;
    isLoading = true;
    elements.refreshButton.disabled = true;
    setConnection("loading", "正在更新");

    const controller = new AbortController();
    const timeout = window.setTimeout(() => controller.abort(), 12000);

    try {
      const response = await fetch(WEATHER_URL, {
        signal: controller.signal,
        cache: "no-store"
      });
      if (!response.ok) throw new Error(`Weather request failed: ${response.status}`);
      const data = await response.json();
      if (!isValidWeather(data)) throw new Error("Weather response is incomplete");

      const fetchedAt = Date.now();
      lastWeatherFetch = fetchedAt;
      writeCache(data, fetchedAt);
      renderWeather(data, fetchedAt);
      setConnection("online", "已更新");
      setStatus("天气已更新 · 每 30 分钟自动刷新");
    } catch {
      const cached = readCache();
      if (cached) {
        renderWeather(cached.data, cached.fetchedAt);
        setConnection("offline", "上次数据");
        setStatus("网络暂时不可用，正在显示上次保存的天气");
      } else {
        showUnavailable();
        setConnection("error", navigator.onLine ? "更新失败" : "已离线");
        setStatus("天气暂时不可用，时钟不受影响；请联网后刷新");
      }
      refreshIcons();
    } finally {
      window.clearTimeout(timeout);
      elements.refreshButton.disabled = false;
      isLoading = false;
    }
  }

  async function toggleFullscreen() {
    try {
      if (document.fullscreenElement) {
        await document.exitFullscreen();
      } else {
        await document.documentElement.requestFullscreen();
      }
    } catch {
      setStatus("无法自动全屏，请使用浏览器菜单中的全屏功能");
    }
  }

  function updateFullscreenButton() {
    const isFullscreen = Boolean(document.fullscreenElement);
    const label = isFullscreen ? "退出全屏" : "进入全屏";
    elements.fullscreenButton.setAttribute("aria-label", label);
    elements.fullscreenButton.title = label;
    elements.fullscreenButton.innerHTML = `<i data-lucide="${isFullscreen ? "minimize" : "maximize"}" aria-hidden="true"></i>`;
    refreshIcons();
    requestWakeLock();
  }

  async function requestWakeLock() {
    if (!("wakeLock" in navigator) || document.visibilityState !== "visible" || wakeLock) return;
    try {
      wakeLock = await navigator.wakeLock.request("screen");
      wakeLock.addEventListener("release", () => { wakeLock = null; });
    } catch {
      // Some browsers require a user gesture or a system display setting instead.
    }
  }

  elements.refreshButton.addEventListener("click", loadWeather);
  elements.fullscreenButton.addEventListener("click", toggleFullscreen);
  document.addEventListener("fullscreenchange", updateFullscreenButton);
  document.addEventListener("pointerdown", requestWakeLock, { once: true });
  document.addEventListener("visibilitychange", () => {
    if (document.visibilityState === "visible") {
      requestWakeLock();
      if (Date.now() - lastWeatherFetch >= CONFIG.refreshInterval) loadWeather();
    }
  });
  window.addEventListener("online", loadWeather);
  window.addEventListener("offline", () => {
    setConnection("offline", "已离线");
    setStatus("网络已断开，时钟继续运行，天气显示上次数据");
  });

  if (!document.fullscreenEnabled) {
    elements.fullscreenButton.disabled = true;
    elements.fullscreenButton.title = "此浏览器不支持自动全屏";
    elements.fullscreenButton.setAttribute("aria-label", "此浏览器不支持自动全屏");
  }

  updateClock();
  window.setInterval(updateClock, 250);
  refreshIcons();

  const cached = readCache();
  if (cached) {
    renderWeather(cached.data, cached.fetchedAt);
    setConnection("offline", "上次数据");
    setStatus("正在更新石岩天气，当前显示上次保存的数据");
  }

  loadWeather();
  requestWakeLock();
  if (new URLSearchParams(window.location.search).get("fullscreen") === "1") {
    toggleFullscreen();
  }
  window.setInterval(loadWeather, CONFIG.refreshInterval);
})();
