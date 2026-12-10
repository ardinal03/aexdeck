(() => {
  'use strict';

  const SCREENS = [
    {
      id: 'dashboard',
      num: '01',
      tabLabel: 'Dashboard',
      routeBadge: 'DashboardRoute · 2-Pane Deck',
      title: 'Bento Control Surface & Pinned Macro Deck',
      src: 'assets/screenshots/01-dashboard.webp',
      portraitSrc: 'assets/screenshots/01-dashboard-portrait.webp',
      alt: 'AEXDeck v2.0.0 2-pane landscape Dashboard showing master volume, symmetrical power and multi-monitor display cards, MPRIS media playback, pinned 4-slot quick actions (Lock, Mic, Fan, Night), notification bell, and pinned Ubuntu apps.',
      desc: 'Widescreen 2-pane Stream Deck layout pairing real-time Bento system controls on the left with a drag-reorderable Ubuntu app macro deck on the right.',
      highlights: [
        'Unified top bar with live host identity (192.168.1.10 · MDNS), instant RTT ping pill, diagnostics sheet, and 1-tap disconnect.',
        'Tactile master volume slider (67%), Power & Display Bento cards, plus 1-tap Lock, Mic Mute, and Fan Auto/Boost quick actions.',
        'Adaptive MPRIS2 media card with live Chrome/Spotify artwork and ±10s pooled seek alongside native rasterized Ubuntu app tiles.'
      ],
      backends: ['PipeWire / pactl', 'MPRIS2 D-Bus', 'UPower', 'Mutter DisplayConfig', 'gio launch']
    },
    {
      id: 'audio',
      num: '02',
      tabLabel: 'Audio Studio',
      routeBadge: 'AudioRoute · PipeWire Mixer',
      title: 'Audio Studio, Mic Gain & Per-App Routing',
      src: 'assets/screenshots/02-audio-studio.webp',
      portraitSrc: 'assets/screenshots/02-audio-studio-portrait.webp',
      alt: 'AEXDeck v2.0.0 Audio Studio showing 3 output sinks, microphone gain slider, and per-application volume and output sink mixer.',
      desc: 'Switch output sinks while seamlessly migrating active playback streams, tune microphone input gain, and mix individual desktop apps in real time.',
      highlights: [
        'Instant sink switching across USB DACs, laptop speakers, Bluetooth headsets, and HDMI/DisplayPort outputs (unplugged ports auto-filtered).',
        'Dedicated Microphone card with 0–100% gain control and live recording indicator synchronized with GNOME Quick Settings.',
        'Per-Application Volume Mixer allowing independent volume, mute, and output device routing per active PipeWire stream.'
      ],
      backends: ['pactl subscribe', 'PipeWire / PulseAudio', 'Sink-Input Routing', 'Zero Polling Push']
    },
    {
      id: 'display',
      num: '03',
      tabLabel: 'Display & Night Light',
      routeBadge: 'DisplayRoute · Multi-Monitor',
      title: 'Multi-Monitor Brightness & GNOME Night Light',
      src: 'assets/screenshots/03-display-nightlight.webp',
      portraitSrc: 'assets/screenshots/03-display-nightlight-portrait.webp',
      alt: 'AEXDeck v2.0.0 Display screen controlling built-in eDP-1 hardware backlight, external MSI DP-1 monitor brightness, quick presets, and GNOME Night Light.',
      desc: 'Unified brightness control across laptop panels and external desktop monitors—even when external monitors lack hardware DDC/CI support.',
      highlights: [
        'Controls built-in eDP-1 hardware backlight via Mutter D-Bus and external monitors via DDC/CI (ddcutil) with automatic Mutter CRTC gamma fallback.',
        'One-tap Quick Presets (Night 15%, Dim 40%, Normal 75%, Max 100%) and Separate vs. Sync-All multi-display linking.',
        'Bidirectional GNOME Night Light toggle with immediate daytime override and warm color temperature control (1700K–6500K).'
      ],
      backends: ['org.gnome.Mutter.DisplayConfig', 'ddcutil (DDC/CI)', 'mutter_gamma CRTC', 'GSettings Night Light']
    },
    {
      id: 'power',
      num: '04',
      tabLabel: 'Power & Thermal',
      routeBadge: 'PowerRoute · Fan & Sensors',
      title: 'Power Profiles, Fan Boost & Thermal Telemetry',
      src: 'assets/screenshots/04-power-thermal.webp',
      portraitSrc: 'assets/screenshots/04-power-thermal-portrait.webp',
      alt: 'AEXDeck v2.0.0 Power and Thermal screen displaying Saver/Balanced/Performance profiles, Fan 1 and Fan 2 RPM, CPU and GPU temperatures, System Resources telemetry (CPU, RAM GiB, multi-disk / and /data, live network speed, uptime), system power actions, and battery health.',
      desc: 'Full thermal and power command center for Ubuntu laptops and workstations with scoped hwmon fan boost and peripheral battery tracking.',
      highlights: [
        'Switch Ubuntu Power Profiles (Saver, Balanced, Performance) bidirectionally with GNOME power-profiles-daemon.',
        'Toggle Laptop Fan Auto (EC Managed) ↔ Max Boost with live dual-fan RPM (2,585 / 2,308 RPM) and CPU/GPU temperature telemetry.',
        'Track laptop battery health + Bluetooth peripherals (UPower/BlueZ + Galaxy Buds L/R/Case) and trigger confirmed Lock, Suspend, Restart, or Shutdown.'
      ],
      backends: ['power-profiles-daemon', 'hwmon pwm_enable', 'UPower + BlueZ', 'Galaxy Buds RFCOMM', 'systemd-logind']
    },
    {
      id: 'apps',
      num: '05',
      tabLabel: 'Apps Launcher',
      routeBadge: 'AppsRoute · Hybrid XDG Catalog',
      title: 'Hybrid XDG Application Launcher',
      src: 'assets/screenshots/05-apps-launcher.webp',
      portraitSrc: 'assets/screenshots/05-apps-launcher-portrait.webp',
      alt: 'AEXDeck v2.0.0 Apps screen listing GNOME Favorites and installed desktop apps with native Ubuntu icons, search bar, category chips, and pin buttons.',
      desc: 'Dynamically discovers launchable GUI desktop entries across APT, ~/.local, JetBrains Toolbox, Snap, and Flatpak—with crisp native icon rendering.',
      highlights: [
        'Prioritizes GNOME Dock Favorites at the top with instant search and category filtering (All, Favorites, Dev, Internet, System, Utilities).',
        'Rasterizes native Ubuntu SVG and PNG icons on-demand via gdk-pixbuf-2.0 with 2-tier memory + disk caching on Android.',
        'One-tap Pin/Unpin onto the Dashboard Macro Deck backed by strict server-side desktop_id allowlisting and Wayland-safe gio launch.'
      ],
      backends: ['XDG .desktop Scanner', 'gdk-pixbuf-2.0 + librsvg', 'GSettings Favorite Apps', 'gio launch']
    },
    {
      id: 'web',
      num: '06',
      tabLabel: 'Web Links',
      routeBadge: 'WebLinksRoute · Chrome Profiles',
      title: 'Web Links & Multi-Profile Chrome Launcher',
      src: 'assets/screenshots/06-web-links.webp',
      portraitSrc: 'assets/screenshots/06-web-links-portrait.webp',
      alt: 'AEXDeck v2.0.0 Web Links screen showing 5 detected Google Chrome profiles, category filters, and brand-tinted web shortcut cards.',
      desc: 'Open curated workspaces and favorite web apps directly inside the exact Google Chrome profile and window mode you need on your Ubuntu desktop.',
      highlights: [
        'Auto-discovers Google Chrome profiles from ~/.config/google-chrome/Local State so work, personal, and dev sessions stay cleanly separated.',
        'Supports opening strict http:// and https:// URLs as New Tab, New Window, Incognito, or App Window (with default browser fallback).',
        'Persistent Room grid pre-seeded with popular shortcuts, instant search, category chips (Social, Video, Work, AI), and custom link editor.'
      ],
      backends: ['Chrome Local State', 'google-chrome --profile-directory', 'xdg-open / gio open', 'Strict URL Validation']
    },
    {
      id: 'bridge',
      num: '07',
      tabLabel: 'Host Bridge',
      routeBadge: 'PairingRoute · Mutual Ed25519',
      title: 'Zero-Config LAN Discovery & Trusted Host Bridge',
      src: 'assets/screenshots/07-connected-bridge.webp',
      portraitSrc: 'assets/screenshots/07-connected-bridge-portrait.webp',
      alt: 'AEXDeck v2.0.0 Manage Connection screen showing mDNS/UDP radar stage, active saved Ubuntu host on port 8443, dev host isolation on port 18443, and manual IP option.',
      desc: 'Seamless mDNS and UDP discovery paired with mutual Ed25519 TLS key-pinning, multi-PC switching, and strict Dev/Prod port isolation.',
      highlights: [
        'Automatic LAN discovery over _aexdeck._tcp mDNS + UDP broadcast fallback plus signed host-initiated wake packets.',
        'Interactive GTK3 pairing approval dialog on Ubuntu pins client & host Ed25519 keys on first trust—zero cloud accounts or passwords.',
        'Cleanly isolates Production (:8443) and Development (:18443) hosts side-by-side with Android Keystore AES-256-GCM identity protection.'
      ],
      backends: ['Avahi mDNS + UDP', 'TLS 1.2+ (aexdeck-1)', 'Mutual Ed25519', 'Android Keystore AES-GCM']
    }
  ];

  const SNIPPETS = {
    deb: {
      raw: `sudo apt install ./aexdeck_2.0.0_amd64.deb

# Enable & start user session daemon (Ubuntu 24.04+ GNOME)
systemctl --user daemon-reload
systemctl --user enable --now aexdeck.service

# Verify D-Bus, PipeWire, Avahi, DDC/CI, hwmon, BlueZ & ports
aexdeck doctor`,
      html: `<span class="cmd">sudo apt install</span> ./aexdeck_2.0.0_amd64.deb

<span class="comment"># Enable &amp; start user session daemon (Ubuntu 24.04+ GNOME)</span>
<span class="cmd">systemctl --user</span> daemon-reload
<span class="cmd">systemctl --user</span> enable --now aexdeck.service

<span class="comment"># Verify D-Bus, PipeWire, Avahi, DDC/CI, hwmon, BlueZ &amp; ports</span>
<span class="cmd">aexdeck</span> doctor`
    },
    hw: {
      raw: `# External monitor hardware brightness via DDC/CI (ddcutil + i2c-dev)
sudo /usr/share/aexdeck/scripts/setup-ddcutil.sh

# Bluetooth headset & peripheral battery telemetry (BlueZ Experimental)
sudo /usr/share/aexdeck/scripts/setup-bluez-battery.sh

# Laptop fan Auto <-> Max Boost control (scoped aexdeck-fan udev group)
sudo /usr/share/aexdeck/scripts/setup-fan-control.sh`,
      html: `<span class="comment"># External monitor hardware brightness via DDC/CI (ddcutil + i2c-dev)</span>
<span class="cmd">sudo</span> /usr/share/aexdeck/scripts/setup-ddcutil.sh

<span class="comment"># Bluetooth headset &amp; peripheral battery telemetry (BlueZ Experimental)</span>
<span class="cmd">sudo</span> /usr/share/aexdeck/scripts/setup-bluez-battery.sh

<span class="comment"># Laptop fan Auto &lt;-&gt; Max Boost control (scoped aexdeck-fan udev group)</span>
<span class="cmd">sudo</span> /usr/share/aexdeck/scripts/setup-fan-control.sh`
    },
    source: {
      raw: `git clone https://github.com/ardinal03/aexdeck.git
cd aexdeck

# Run Go test suite + contract verification & build host binary / .deb
go test -race ./...
./scripts/package.sh

# Build Android client release APK (JDK 21 + Android SDK 35)
cd android && ./gradlew testDebugUnitTest assembleRelease --no-daemon`,
      html: `<span class="cmd">git clone</span> https://github.com/ardinal03/aexdeck.git
<span class="cmd">cd</span> aexdeck

<span class="comment"># Run Go test suite + contract verification &amp; build host binary / .deb</span>
<span class="cmd">go test</span> -race ./...
<span class="cmd">./scripts/package.sh</span>

<span class="comment"># Build Android client release APK (JDK 21 + Android SDK 35)</span>
<span class="cmd">cd</span> android &amp;&amp; <span class="cmd">./gradlew</span> testDebugUnitTest assembleRelease --no-daemon`
    }
  };

  let activeIndex = 0;
  let activeOrientation = 'landscape';
  let activeSnippet = 'deb';

  // Showcase DOM elements
  const tabsContainer = document.getElementById('screen-tabs');
  const tabletFrame = document.getElementById('showcase-tablet-frame');
  const stageImg = document.getElementById('showcase-img');
  const stageWrap = document.getElementById('showcase-screen-wrap');
  const heroWrap = document.getElementById('hero-screen-wrap');
  const routeEl = document.getElementById('inspector-route');
  const titleEl = document.getElementById('inspector-title');
  const descEl = document.getElementById('inspector-desc');
  const listEl = document.getElementById('inspector-highlights');
  const backendsEl = document.getElementById('inspector-backends');
  const counterEl = document.getElementById('stage-counter');
  const prevBtn = document.getElementById('stage-prev');
  const nextBtn = document.getElementById('stage-next');
  const orientLandscapeBtn = document.getElementById('orient-landscape');
  const orientPortraitBtn = document.getElementById('orient-portrait');

  // Lightbox DOM elements
  const lightbox = document.getElementById('lightbox');
  const lightboxImg = document.getElementById('lightbox-img');
  const lightboxTitle = document.getElementById('lightbox-title');
  const lightboxClose = document.getElementById('lightbox-close');
  const lightboxPrev = document.getElementById('lightbox-prev');
  const lightboxNext = document.getElementById('lightbox-next');
  let lightboxIndex = 0;

  function getScreenSrc(screen) {
    return activeOrientation === 'portrait' && screen.portraitSrc ? screen.portraitSrc : screen.src;
  }

  function formatCounter(screen) {
    const resLabel = activeOrientation === 'portrait' ? '1600×2560 Portrait' : '2560×1600 Landscape';
    return `${screen.num} / 0${SCREENS.length} · ${resLabel}`;
  }

  function preloadScreen(idx) {
    const item = SCREENS[(idx + SCREENS.length) % SCREENS.length];
    const img = new Image();
    img.src = getScreenSrc(item);
  }

  function setOrientation(mode) {
    const next = mode === 'portrait' ? 'portrait' : 'landscape';
    if (next === activeOrientation) return;
    activeOrientation = next;
    const isPortrait = activeOrientation === 'portrait';

    if (orientLandscapeBtn) {
      orientLandscapeBtn.classList.toggle('active', !isPortrait);
      orientLandscapeBtn.setAttribute('aria-pressed', !isPortrait ? 'true' : 'false');
    }
    if (orientPortraitBtn) {
      orientPortraitBtn.classList.toggle('active', isPortrait);
      orientPortraitBtn.setAttribute('aria-pressed', isPortrait ? 'true' : 'false');
    }
    if (tabletFrame) {
      tabletFrame.classList.toggle('is-portrait', isPortrait);
    }
    if (lightboxImg) {
      lightboxImg.classList.toggle('is-portrait', isPortrait);
    }

    selectScreen(activeIndex);
    if (lightbox && lightbox.classList.contains('open')) {
      updateLightboxContent();
    }
  }

  function renderTabs() {
    if (!tabsContainer) return;
    tabsContainer.innerHTML = '';
    SCREENS.forEach((screen, idx) => {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'screen-tab' + (idx === activeIndex ? ' active' : '');
      btn.setAttribute('role', 'tab');
      btn.setAttribute('aria-selected', idx === activeIndex ? 'true' : 'false');
      btn.innerHTML = `<span class="tab-num">${screen.num}</span><span>${screen.tabLabel}</span>`;
      btn.addEventListener('click', () => selectScreen(idx));
      tabsContainer.appendChild(btn);
    });
  }

  function selectScreen(idx) {
    activeIndex = (idx + SCREENS.length) % SCREENS.length;
    const s = SCREENS[activeIndex];

    if (tabsContainer) {
      Array.from(tabsContainer.children).forEach((btn, i) => {
        const isCurrent = i === activeIndex;
        btn.classList.toggle('active', isCurrent);
        btn.setAttribute('aria-selected', isCurrent ? 'true' : 'false');
      });
    }

    if (stageImg) {
      const isPortrait = activeOrientation === 'portrait';
      stageImg.style.opacity = '0.35';
      setTimeout(() => {
        stageImg.src = getScreenSrc(s);
        stageImg.alt = s.alt;
        stageImg.width = isPortrait ? 1600 : 2560;
        stageImg.height = isPortrait ? 2560 : 1600;
        stageImg.style.opacity = '1';
      }, 90);
    }

    if (routeEl) routeEl.textContent = s.routeBadge;
    if (titleEl) titleEl.textContent = s.title;
    if (descEl) descEl.textContent = s.desc;
    if (counterEl) counterEl.textContent = formatCounter(s);

    if (listEl) {
      listEl.innerHTML = s.highlights
        .map((h) => `<li><span class="highlight-bullet"></span><span>${h}</span></li>`)
        .join('');
    }

    if (backendsEl) {
      backendsEl.innerHTML = s.backends
        .map((b) => `<span class="backend-tag">${b}</span>`)
        .join('');
    }

    preloadScreen(activeIndex + 1);
    preloadScreen(activeIndex - 1);
  }

  function openLightbox(idx) {
    lightboxIndex = (idx + SCREENS.length) % SCREENS.length;
    updateLightboxContent();
    lightbox.classList.add('open');
    lightbox.setAttribute('aria-hidden', 'false');
    document.body.style.overflow = 'hidden';
  }

  function updateLightboxContent() {
    const s = SCREENS[lightboxIndex];
    const isPortrait = activeOrientation === 'portrait';
    lightboxImg.classList.toggle('is-portrait', isPortrait);
    lightboxImg.src = getScreenSrc(s);
    lightboxImg.alt = s.alt;
    lightboxTitle.textContent = `${s.num}. ${s.title} (${isPortrait ? 'Portrait' : 'Landscape'})`;
  }

  function closeLightbox() {
    lightbox.classList.remove('open');
    lightbox.setAttribute('aria-hidden', 'true');
    document.body.style.overflow = '';
  }

  if (prevBtn) prevBtn.addEventListener('click', () => selectScreen(activeIndex - 1));
  if (nextBtn) nextBtn.addEventListener('click', () => selectScreen(activeIndex + 1));
  if (orientLandscapeBtn) orientLandscapeBtn.addEventListener('click', () => setOrientation('landscape'));
  if (orientPortraitBtn) orientPortraitBtn.addEventListener('click', () => setOrientation('portrait'));

  if (stageWrap) {
    stageWrap.addEventListener('click', () => openLightbox(activeIndex));
  }
  if (heroWrap) {
    heroWrap.addEventListener('click', () => openLightbox(0));
  }

  if (lightboxClose) lightboxClose.addEventListener('click', closeLightbox);
  if (lightboxPrev) {
    lightboxPrev.addEventListener('click', (e) => {
      e.stopPropagation();
      lightboxIndex = (lightboxIndex - 1 + SCREENS.length) % SCREENS.length;
      updateLightboxContent();
    });
  }
  if (lightboxNext) {
    lightboxNext.addEventListener('click', (e) => {
      e.stopPropagation();
      lightboxIndex = (lightboxIndex + 1) % SCREENS.length;
      updateLightboxContent();
    });
  }
  if (lightbox) {
    lightbox.addEventListener('click', (e) => {
      if (e.target === lightbox || e.target.classList.contains('lightbox-img-wrap')) {
        closeLightbox();
      }
    });
  }

  document.addEventListener('keydown', (e) => {
    if (lightbox && lightbox.classList.contains('open')) {
      if (e.key === 'Escape') closeLightbox();
      if (e.key === 'ArrowLeft') {
        lightboxIndex = (lightboxIndex - 1 + SCREENS.length) % SCREENS.length;
        updateLightboxContent();
      }
      if (e.key === 'ArrowRight') {
        lightboxIndex = (lightboxIndex + 1) % SCREENS.length;
        updateLightboxContent();
      }
      return;
    }
    if (e.key === 'ArrowLeft' && document.activeElement?.closest('#showcase')) {
      selectScreen(activeIndex - 1);
    } else if (e.key === 'ArrowRight' && document.activeElement?.closest('#showcase')) {
      selectScreen(activeIndex + 1);
    }
  });

  // Terminal Tabs & Copy Button
  const termTabs = document.querySelectorAll('.term-tab');
  const termCode = document.getElementById('terminal-code');
  const copyBtn = document.getElementById('copy-cmd-btn');

  function setSnippet(key) {
    if (!SNIPPETS[key] || !termCode) return;
    activeSnippet = key;
    termCode.innerHTML = SNIPPETS[key].html;
    termTabs.forEach((t) => {
      t.classList.toggle('active', t.dataset.snippet === key);
    });
  }

  termTabs.forEach((tab) => {
    tab.addEventListener('click', () => setSnippet(tab.dataset.snippet));
  });

  if (copyBtn) {
    copyBtn.addEventListener('click', async () => {
      const raw = SNIPPETS[activeSnippet]?.raw || '';
      try {
        await navigator.clipboard.writeText(raw);
        copyBtn.textContent = 'Copied!';
        copyBtn.classList.add('copied');
        setTimeout(() => {
          copyBtn.textContent = 'Copy';
          copyBtn.classList.remove('copied');
        }, 1800);
      } catch (_) {
        copyBtn.textContent = 'Press Ctrl+C';
      }
    });
  }

  // Mobile Menu Toggle
  const menuToggle = document.getElementById('menu-toggle');
  const navLinks = document.getElementById('nav-links');
  if (menuToggle && navLinks) {
    menuToggle.addEventListener('click', () => {
      const expanded = navLinks.classList.toggle('open');
      menuToggle.setAttribute('aria-expanded', expanded ? 'true' : 'false');
    });
    navLinks.querySelectorAll('a').forEach((link) => {
      link.addEventListener('click', () => {
        navLinks.classList.remove('open');
        menuToggle.setAttribute('aria-expanded', 'false');
      });
    });
  }

  // Initialize
  renderTabs();
  selectScreen(0);
  setSnippet('deb');
})();
