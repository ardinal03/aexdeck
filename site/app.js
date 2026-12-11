(() => {
  'use strict';

  // Mobile navigation hamburger toggle
  const menuToggle = document.getElementById('menu-toggle');
  const navLinks = document.getElementById('nav-links');
  const siteHeader = document.querySelector('.site-header');

  if (menuToggle && navLinks) {
    const closeMenu = () => {
      navLinks.classList.remove('open');
      menuToggle.setAttribute('aria-expanded', 'false');
    };

    menuToggle.addEventListener('click', () => {
      const expanded = navLinks.classList.toggle('open');
      menuToggle.setAttribute('aria-expanded', expanded ? 'true' : 'false');
    });

    navLinks.querySelectorAll('a').forEach((link) => {
      link.addEventListener('click', closeMenu);
    });

    document.addEventListener('click', (event) => {
      if (navLinks.classList.contains('open') && siteHeader && !siteHeader.contains(event.target)) {
        closeMenu();
      }
    });

    document.addEventListener('keydown', (event) => {
      if (event.key === 'Escape' && navLinks.classList.contains('open')) {
        closeMenu();
        menuToggle.focus();
      }
    });

    const desktopMedia = window.matchMedia('(min-width: 721px)');
    const handleMediaChange = (event) => {
      if (event.matches) closeMenu();
    };
    if (desktopMedia.addEventListener) {
      desktopMedia.addEventListener('change', handleMediaChange);
    } else if (desktopMedia.addListener) {
      desktopMedia.addListener(handleMediaChange);
    }
  }

  const prefersReducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  const hasFinePointer = window.matchMedia('(hover: hover) and (pointer: fine)').matches;

  // Soft cursor-following ambient spotlight (desktop fine pointer only)
  const ambientCursor = document.getElementById('ambient-cursor');
  if (ambientCursor && !prefersReducedMotion && hasFinePointer) {
    let cursorTargetX = 0;
    let cursorTargetY = 0;
    let cursorX = 0;
    let cursorY = 0;
    let cursorInitialized = false;
    let cursorRaf = null;

    function animateCursor() {
      const ease = 0.08;
      cursorX += (cursorTargetX - cursorX) * ease;
      cursorY += (cursorTargetY - cursorY) * ease;

      ambientCursor.style.setProperty('--cursor-x', `${cursorX.toFixed(1)}px`);
      ambientCursor.style.setProperty('--cursor-y', `${cursorY.toFixed(1)}px`);

      if (Math.abs(cursorTargetX - cursorX) < 0.4 && Math.abs(cursorTargetY - cursorY) < 0.4) {
        cursorRaf = null;
        return;
      }

      cursorRaf = window.requestAnimationFrame(animateCursor);
    }

    window.addEventListener('pointermove', (event) => {
      cursorTargetX = event.clientX;
      cursorTargetY = event.clientY;

      if (!cursorInitialized) {
        cursorX = cursorTargetX;
        cursorY = cursorTargetY;
        ambientCursor.style.setProperty('--cursor-x', `${cursorX.toFixed(1)}px`);
        ambientCursor.style.setProperty('--cursor-y', `${cursorY.toFixed(1)}px`);
        cursorInitialized = true;
      }

      ambientCursor.classList.add('is-visible');

      if (cursorRaf === null) {
        cursorRaf = window.requestAnimationFrame(animateCursor);
      }
    });

    const hideCursor = () => {
      ambientCursor.classList.remove('is-visible');
    };

    document.documentElement.addEventListener('pointerleave', hideCursor);
    window.addEventListener('blur', hideCursor);
  }

  // Auto-rotating headline device label ("Android Phone" <-> "Android Tablet")
  const rotator = document.getElementById('device-rotator');
  if (rotator && !prefersReducedMotion) {
    const items = Array.from(rotator.querySelectorAll('.rotator-item'));
    if (items.length >= 2) {
      let activeIndex = 0;
      let intervalId = null;
      let cleanupTimer = null;

      function step() {
        const prev = items[activeIndex];
        const nextIndex = (activeIndex + 1) % items.length;
        const next = items[nextIndex];

        if (cleanupTimer !== null) {
          window.clearTimeout(cleanupTimer);
          cleanupTimer = null;
        }

        next.classList.remove('is-exiting');
        prev.classList.remove('is-active');
        prev.classList.add('is-exiting');
        prev.setAttribute('aria-hidden', 'true');

        next.classList.add('is-active');
        next.removeAttribute('aria-hidden');

        activeIndex = nextIndex;

        cleanupTimer = window.setTimeout(() => {
          prev.classList.add('no-transition');
          prev.classList.remove('is-exiting');
          void prev.offsetWidth;
          prev.classList.remove('no-transition');
          cleanupTimer = null;
        }, 560);
      }

      function start() {
        if (intervalId === null) {
          intervalId = window.setInterval(step, 3000);
        }
      }

      function stop() {
        if (intervalId !== null) {
          window.clearInterval(intervalId);
          intervalId = null;
        }
      }

      start();

      document.addEventListener('visibilitychange', () => {
        if (document.hidden) {
          stop();
        } else {
          start();
        }
      });
    }
  }

  const stage = document.getElementById('hero-stage');
  const featureCarousel = document.getElementById('feature-carousel');
  const allOrientationSwitches = Array.from(document.querySelectorAll('[data-focus-target]'));
  const deviceButtons = stage ? Array.from(stage.querySelectorAll('[data-device]')) : [];
  let syncCarouselLayout = null;

  function setOrientation(mode) {
    if (mode !== 'landscape' && mode !== 'portrait') return;

    if (stage) {
      stage.dataset.focus = mode;
    }

    if (featureCarousel) {
      featureCarousel.dataset.orientation = mode;
      if (syncCarouselLayout) {
        window.requestAnimationFrame(syncCarouselLayout);
      }
    }

    deviceButtons.forEach((btn) => {
      btn.setAttribute('aria-pressed', btn.dataset.device === mode ? 'true' : 'false');
    });

    allOrientationSwitches.forEach((btn) => {
      const active = btn.dataset.focusTarget === mode;
      btn.classList.toggle('is-active', active);
      btn.setAttribute('aria-pressed', active ? 'true' : 'false');
    });
  }

  deviceButtons.forEach((btn) => {
    btn.addEventListener('click', () => {
      setOrientation(btn.dataset.device);
    });
  });

  allOrientationSwitches.forEach((btn) => {
    btn.addEventListener('click', () => {
      setOrientation(btn.dataset.focusTarget);
    });
  });

  if (stage) {
    // Silky 3D cursor tilt parallax for fine pointers (respects reduced motion)

  if (!prefersReducedMotion && hasFinePointer) {
    let targetRotX = 0;
    let targetRotY = 0;
    let targetShiftX = 0;
    let targetShiftY = 0;

    let currentRotX = 0;
    let currentRotY = 0;
    let currentShiftX = 0;
    let currentShiftY = 0;

    let rafId = null;

    function animate() {
      const ease = 0.1;
      currentRotX += (targetRotX - currentRotX) * ease;
      currentRotY += (targetRotY - currentRotY) * ease;
      currentShiftX += (targetShiftX - currentShiftX) * ease;
      currentShiftY += (targetShiftY - currentShiftY) * ease;

      stage.style.setProperty('--tilt-x', `${currentRotX.toFixed(3)}deg`);
      stage.style.setProperty('--tilt-y', `${currentRotY.toFixed(3)}deg`);
      stage.style.setProperty('--shift-x', `${currentShiftX.toFixed(2)}px`);
      stage.style.setProperty('--shift-y', `${currentShiftY.toFixed(2)}px`);

      const settled =
        Math.abs(targetRotX - currentRotX) < 0.02 &&
        Math.abs(targetRotY - currentRotY) < 0.02 &&
        Math.abs(targetShiftX - currentShiftX) < 0.02 &&
        Math.abs(targetShiftY - currentShiftY) < 0.02;

      if (settled) {
        rafId = null;
        return;
      }

      rafId = window.requestAnimationFrame(animate);
    }

    function scheduleAnimate() {
      if (rafId === null) {
        rafId = window.requestAnimationFrame(animate);
      }
    }

    stage.addEventListener('pointermove', (event) => {
      const rect = stage.getBoundingClientRect();
      if (!rect.width || !rect.height) return;

      const nx = ((event.clientX - rect.left) / rect.width - 0.5) * 2;
      const ny = ((event.clientY - rect.top) / rect.height - 0.5) * 2;
      const clampedX = Math.max(-1, Math.min(1, nx));
      const clampedY = Math.max(-1, Math.min(1, ny));

      targetRotY = clampedX * 6.5;
      targetRotX = -clampedY * 5.5;
      targetShiftX = clampedX * 12;
      targetShiftY = clampedY * 10;
      scheduleAnimate();
    });

    stage.addEventListener('pointerleave', () => {
      targetRotX = 0;
      targetRotY = 0;
      targetShiftX = 0;
      targetShiftY = 0;
      scheduleAnimate();
    });
  }
  }

  // Clean Interactive 3-Node Architecture Switcher
  const archStage = document.getElementById('arch-stage');
  if (archStage) {
    const archNodes = Array.from(archStage.querySelectorAll('[data-arch-node]'));
    const detailEl = document.getElementById('arch-detail');
    const kickerEl = document.getElementById('arch-detail-kicker');
    const titleEl = document.getElementById('arch-detail-title');
    const descEl = document.getElementById('arch-detail-desc');
    const highlightsEl = document.getElementById('arch-detail-highlights');

    const ARCH_NODES = {
      client: {
        kicker: 'ANDROID APP',
        title: 'Tap and slide from your phone or tablet',
        desc: 'A clean, native Android app (built with Kotlin & Jetpack Compose) that adapts automatically between phone and tablet screens—giving you instant tactile controls that stay synced live.',
        highlights: [
          'Fits both phone & tablet layouts',
          'Native Android performance (Kotlin)',
          'Reconnects automatically on Wi-Fi',
        ],
      },
      wire: {
        kicker: 'DIRECT WI-FI',
        title: 'Fast, private connection on your home network',
        desc: 'Your phone finds your Ubuntu desktop automatically on the same Wi-Fi and talks to it directly over an encrypted TLS + Ed25519 link—no cloud relay, no login, and no internet required.',
        highlights: [
          'Finds your desktop automatically',
          'Encrypted direct link (TLS + Ed25519)',
          'Works 100% offline from the cloud',
        ],
      },
      host: {
        kicker: 'UBUNTU DESKTOP',
        title: 'Quiet background companion on Ubuntu',
        desc: 'A lightweight native Go app sits unobtrusively in your top bar and connects straight to Ubuntu’s audio, display, media, power, and app launcher—so every tap responds immediately.',
        highlights: [
          'Lightweight native Go background app',
          'Direct Ubuntu audio, display & media control',
          'Starts quietly when you log in',
        ],
      },
    };

    let swapTimer = null;

    function selectArchNode(key) {
      const entry = ARCH_NODES[key];
      if (!entry) return;

      archNodes.forEach((node) => {
        const active = node.dataset.archNode === key;
        node.classList.toggle('is-selected', active);
        node.setAttribute('aria-selected', active ? 'true' : 'false');
      });

      const applyContent = () => {
        if (kickerEl) kickerEl.textContent = entry.kicker;
        if (titleEl) titleEl.textContent = entry.title;
        if (descEl) descEl.textContent = entry.desc;
        if (highlightsEl) {
          highlightsEl.textContent = '';
          entry.highlights.forEach((text) => {
            const li = document.createElement('li');
            li.textContent = text;
            highlightsEl.appendChild(li);
          });
        }
      };

      if (!detailEl || prefersReducedMotion) {
        applyContent();
        return;
      }

      if (swapTimer !== null) window.clearTimeout(swapTimer);
      detailEl.classList.add('is-updating');
      swapTimer = window.setTimeout(() => {
        applyContent();
        detailEl.classList.remove('is-updating');
        swapTimer = null;
      }, 130);
    }

    archNodes.forEach((node) => {
      node.addEventListener('click', () => {
        selectArchNode(node.dataset.archNode);
      });
    });
  }

  // Shipped Features Full-Width Horizontal Moving Carousel (edge Back/Next + progress dots + swipe)
  if (featureCarousel) {
    const viewport = document.getElementById('feature-viewport');
    const track = document.getElementById('feature-track');
    const cards = Array.from(featureCarousel.querySelectorAll('.feature-card'));
    const dots = Array.from(featureCarousel.querySelectorAll('.feature-dot'));
    const prevBtn = document.getElementById('feature-prev-btn');
    const nextBtn = document.getElementById('feature-next-btn');

    const SLIDE_DURATION = 5500;
    let currentIndex = 0;
    let remainingMs = SLIDE_DURATION;
    let timerStartedAt = 0;
    let autoTimer = null;
    let isHovered = false;
    let isFocused = false;

    function updateTrackPosition() {
      if (!viewport || !track || !cards.length) return;
      const targetCard = cards[currentIndex];
      const offset = targetCard.offsetLeft + targetCard.offsetWidth / 2 - viewport.clientWidth / 2;
      track.style.transform = `translate3d(${(-offset).toFixed(1)}px, 0, 0)`;
    }

    syncCarouselLayout = updateTrackPosition;

    function updateBoundaryNav() {
      const atStart = currentIndex === 0;
      const atEnd = currentIndex === cards.length - 1;

      if (prevBtn) {
        prevBtn.classList.toggle('is-hidden', atStart);
        prevBtn.disabled = atStart;
        prevBtn.setAttribute('aria-hidden', atStart ? 'true' : 'false');
      }

      if (nextBtn) {
        nextBtn.classList.toggle('is-hidden', atEnd);
        nextBtn.disabled = atEnd;
        nextBtn.setAttribute('aria-hidden', atEnd ? 'true' : 'false');
      }
    }

    function restartDotProgress() {
      dots.forEach((dot, idx) => {
        const fill = dot.querySelector('.feature-dot-fill');
        if (!fill) return;
        fill.classList.remove('is-running');
        if (idx === currentIndex) {
          if (prefersReducedMotion) {
            fill.style.transform = 'scaleX(1)';
          } else {
            fill.style.transform = '';
            void fill.offsetWidth;
            fill.classList.add('is-running');
          }
        } else {
          fill.style.transform = '';
        }
      });
    }

    function scheduleAuto(delay) {
      if (prefersReducedMotion || cards.length < 2) return;
      if (autoTimer !== null) window.clearTimeout(autoTimer);
      remainingMs = delay;
      timerStartedAt = performance.now();
      autoTimer = window.setTimeout(() => {
        autoTimer = null;
        goTo((currentIndex + 1) % cards.length);
      }, remainingMs);
    }

    function pauseAuto() {
      if (prefersReducedMotion || autoTimer === null) return;
      const elapsed = performance.now() - timerStartedAt;
      remainingMs = Math.max(200, remainingMs - elapsed);
      window.clearTimeout(autoTimer);
      autoTimer = null;
      featureCarousel.classList.add('is-paused');
    }

    function resumeAuto() {
      if (prefersReducedMotion || isHovered || isFocused || document.hidden) return;
      featureCarousel.classList.remove('is-paused');
      if (autoTimer === null) {
        scheduleAuto(remainingMs);
      }
    }

    function goTo(index) {
      if (!cards.length) return;
      currentIndex = Math.max(0, Math.min(cards.length - 1, index));

      cards.forEach((card, idx) => {
        card.classList.toggle('is-active', idx === currentIndex);
      });

      dots.forEach((dot, idx) => {
        const active = idx === currentIndex;
        dot.classList.toggle('is-active', active);
        dot.setAttribute('aria-selected', active ? 'true' : 'false');
      });

      updateBoundaryNav();
      updateTrackPosition();

      if (!prefersReducedMotion) {
        featureCarousel.classList.toggle('is-paused', isHovered || isFocused || document.hidden);
        restartDotProgress();
        if (!isHovered && !isFocused && !document.hidden) {
          scheduleAuto(SLIDE_DURATION);
        } else {
          if (autoTimer !== null) {
            window.clearTimeout(autoTimer);
            autoTimer = null;
          }
          remainingMs = SLIDE_DURATION;
        }
      } else {
        restartDotProgress();
      }
    }

    if (prevBtn) {
      prevBtn.addEventListener('click', () => {
        if (currentIndex > 0) goTo(currentIndex - 1);
      });
    }

    if (nextBtn) {
      nextBtn.addEventListener('click', () => {
        if (currentIndex < cards.length - 1) goTo(currentIndex + 1);
      });
    }

    dots.forEach((dot, idx) => {
      dot.addEventListener('click', () => {
        if (idx !== currentIndex) goTo(idx);
      });
    });

    cards.forEach((card, idx) => {
      card.addEventListener('click', () => {
        if (idx !== currentIndex) {
          goTo(idx);
        }
      });
    });

    // Touch swipe support on mobile
    if (viewport) {
      let touchStartX = 0;
      let touchStartY = 0;

      viewport.addEventListener(
        'touchstart',
        (event) => {
          if (event.touches.length !== 1) return;
          touchStartX = event.touches[0].clientX;
          touchStartY = event.touches[0].clientY;
        },
        { passive: true }
      );

      viewport.addEventListener(
        'touchend',
        (event) => {
          if (!event.changedTouches.length) return;
          const dx = event.changedTouches[0].clientX - touchStartX;
          const dy = event.changedTouches[0].clientY - touchStartY;
          if (Math.abs(dx) > 40 && Math.abs(dx) > Math.abs(dy)) {
            if (dx < 0 && currentIndex < cards.length - 1) {
              goTo(currentIndex + 1);
            } else if (dx > 0 && currentIndex > 0) {
              goTo(currentIndex - 1);
            }
          }
        },
        { passive: true }
      );
    }

    featureCarousel.addEventListener('mouseenter', () => {
      isHovered = true;
      pauseAuto();
    });

    featureCarousel.addEventListener('mouseleave', () => {
      isHovered = false;
      resumeAuto();
    });

    featureCarousel.addEventListener('focusin', () => {
      isFocused = true;
      pauseAuto();
    });

    featureCarousel.addEventListener('focusout', (event) => {
      if (!featureCarousel.contains(event.relatedTarget)) {
        isFocused = false;
        resumeAuto();
      }
    });

    document.addEventListener('visibilitychange', () => {
      if (document.hidden) {
        pauseAuto();
      } else {
        resumeAuto();
      }
    });

    window.addEventListener('resize', updateTrackPosition, { passive: true });
    updateBoundaryNav();
    updateTrackPosition();
    restartDotProgress();

    if (!prefersReducedMotion) {
      scheduleAuto(SLIDE_DURATION);
    }
  }

  // QuickStart Copy-to-Clipboard
  const copyBtn = document.getElementById('qs-copy-btn');
  const ubuntuCmd = document.getElementById('qs-ubuntu-cmd');

  if (copyBtn && ubuntuCmd) {
    let copyResetTimer = null;
    const copyLabel = copyBtn.querySelector('span');

    copyBtn.addEventListener('click', () => {
      const text = (ubuntuCmd.textContent || '').trim();
      if (!text) return;

      const onCopied = () => {
        copyBtn.classList.add('is-copied');
        if (copyLabel) copyLabel.textContent = 'Copied';
        if (copyResetTimer !== null) window.clearTimeout(copyResetTimer);
        copyResetTimer = window.setTimeout(() => {
          copyBtn.classList.remove('is-copied');
          if (copyLabel) copyLabel.textContent = 'Copy';
          copyResetTimer = null;
        }, 1800);
      };

      if (navigator.clipboard && navigator.clipboard.writeText) {
        navigator.clipboard.writeText(text).then(onCopied).catch(() => {});
      } else {
        const helper = document.createElement('textarea');
        helper.value = text;
        helper.setAttribute('readonly', '');
        helper.style.position = 'fixed';
        helper.style.opacity = '0';
        document.body.appendChild(helper);
        helper.select();
        try {
          document.execCommand('copy');
          onCopied();
        } catch (_) {}
        document.body.removeChild(helper);
      }
    });
  }

  // Fixed Floating Dock Visibility (hidden when Hero OR Footer is in view)
  const heroSection = document.querySelector('.hero');
  const footerSection = document.getElementById('site-footer');
  const floatingDock = document.getElementById('floating-dock');

  if (floatingDock && 'IntersectionObserver' in window && (heroSection || footerSection)) {
    let heroVisible = Boolean(heroSection);
    let footerVisible = false;

    const syncDock = () => {
      const visible = !heroVisible && !footerVisible;
      floatingDock.classList.toggle('is-visible', visible);
      floatingDock.setAttribute('aria-hidden', visible ? 'false' : 'true');
      floatingDock.inert = !visible;
    };

    const dockObserver = new IntersectionObserver(
      (entries) => {
        entries.forEach((entry) => {
          if (entry.target === heroSection) {
            heroVisible = entry.isIntersecting;
          } else if (entry.target === footerSection) {
            footerVisible = entry.isIntersecting;
          }
        });
        syncDock();
      },
      { threshold: 0.08 }
    );

    if (heroSection) dockObserver.observe(heroSection);
    if (footerSection) dockObserver.observe(footerSection);
  }

  // Navbar Scroll-Spy for Section Anchors
  if (navLinks && 'IntersectionObserver' in window) {
    const sections = Array.from(document.querySelectorAll('main section[id]'));
    const navAnchors = Array.from(navLinks.querySelectorAll('a[href^="#"]'));

    if (sections.length && navAnchors.length) {
      const observer = new IntersectionObserver(
        (entries) => {
          entries.forEach((entry) => {
            if (!entry.isIntersecting) return;
            const id = `#${entry.target.id}`;
            navAnchors.forEach((anchor) => {
              anchor.classList.toggle('active', anchor.getAttribute('href') === id);
            });
          });
        },
        { rootMargin: '-35% 0px -55% 0px' }
      );

      sections.forEach((section) => observer.observe(section));
    }
  }

  // Gradual Scroll Fade Reveal & Soft Viewport Bottom Edge
  const revealEls = Array.from(document.querySelectorAll('[data-reveal]'));
  const bottomFade = document.getElementById('viewport-bottom-fade');

  if (revealEls.length && !prefersReducedMotion) {
    document.documentElement.classList.add('js-reveal');
  }

  if (revealEls.length || bottomFade) {
    let scrollRaf = null;

    function updateScrollFade() {
      scrollRaf = null;
      const vh = window.innerHeight;
      const docHeight = document.documentElement.scrollHeight;
      const atBottom = window.scrollY + vh >= docHeight - 24;
      const canScroll = docHeight > vh + 32;

      if (bottomFade) {
        bottomFade.classList.toggle('is-hidden', !canScroll || atBottom);
      }

      if (!prefersReducedMotion && revealEls.length) {
        const startY = vh * 0.98;
        const endY = vh * 0.64;
        const span = Math.max(1, startY - endY);

        revealEls.forEach((el) => {
          if (atBottom) {
            el.style.setProperty('--reveal', '1');
            return;
          }

          const rect = el.getBoundingClientRect();
          const raw = Math.max(0, Math.min(1, (startY - rect.top) / span));
          const eased = raw * raw * (3 - 2 * raw);
          el.style.setProperty('--reveal', eased.toFixed(3));
        });
      }
    }

    function scheduleScrollFade() {
      if (scrollRaf === null) {
        scrollRaf = window.requestAnimationFrame(updateScrollFade);
      }
    }

    updateScrollFade();
    window.addEventListener('scroll', scheduleScrollFade, { passive: true });
    window.addEventListener('resize', scheduleScrollFade, { passive: true });
  }
})();
