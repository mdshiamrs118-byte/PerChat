// Runs before the page's own scripts. Lets the AI (and the user watching) see what the app is doing.
(function () {
  if (window.__pc) return;
  var log = [], errs = [], els = [], grids = [];
  function note(s) { s = String(s).slice(0, 200); if (log.length < 12) log.push(s); if (errs.length < 12 && !/^(ALERT|CONFIRM|PROMPT)/.test(s) && errs.indexOf(s) < 0) errs.push(s); }
  window.addEventListener('error', function (e) {
    note(e.message ? 'ERROR: ' + e.message + ' (line ' + e.lineno + ')' : 'ERROR: could not load ' + ((e.target && (e.target.src || e.target.href)) || 'a file'));
  }, true);
  window.addEventListener('unhandledrejection', function (e) { note('ERROR: ' + e.reason); });
  var cerr = console.error; console.error = function () { note('console.error: ' + [].slice.call(arguments).join(' ')); cerr.apply(console, arguments); };
  window.alert = function (m) { note('ALERT shown: ' + m); };
  window.confirm = function (m) { note('CONFIRM shown (answered OK): ' + m); return true; };
  window.prompt = function (m, d) { note('PROMPT shown (answered with the default): ' + m); return d || ''; };

  // remember which elements listen for taps
  var add = EventTarget.prototype.addEventListener;
  EventTarget.prototype.addEventListener = function (type) {
    if (/^(click|touchstart|touchend|pointerdown|pointerup|mousedown|mouseup|contextmenu)$/.test(type) && this instanceof Element) this.__tap = true;
    return add.apply(this, arguments);
  };

  function visible(e) {
    var r = e.getBoundingClientRect();
    if (r.width < 2 || r.height < 2) return false;
    var s = getComputedStyle(e);
    return s.visibility !== 'hidden' && s.display !== 'none' && +s.opacity > 0.05;
  }
  function clickable(e) {
    if (/^(BUTTON|A|INPUT|SELECT|TEXTAREA|SUMMARY)$/.test(e.tagName)) return true;
    if (e.__tap || e.onclick || e.onmousedown || e.ontouchstart || e.onpointerdown || e.getAttribute('role') === 'button') return true;
    return getComputedStyle(e).cursor === 'pointer' && (!e.parentElement || getComputedStyle(e.parentElement).cursor !== 'pointer');
  }
  function words(e) { return (e.innerText || e.value || e.getAttribute('aria-label') || e.title || e.placeholder || e.alt || '').replace(/\s+/g, ' ').trim(); }

  // boards: many same-sized siblings laid out in rows
  function findGrids() {
    var found = [];
    var all = document.body ? [document.body].concat([].slice.call(document.body.querySelectorAll('*'))) : [];
    for (var i = 0; i < all.length && found.length < 3; i++) {
      var p = all[i], kids = [].filter.call(p.children, visible);
      if (kids.length < 9) continue;
      var first = kids[0].getBoundingClientRect();
      var same = kids.filter(function (k) { var r = k.getBoundingClientRect(); return Math.abs(r.width - first.width) < 3 && Math.abs(r.height - first.height) < 3; });
      if (same.length < kids.length * 0.95) continue;
      var rows = [];
      same.map(function (k) { return { e: k, r: k.getBoundingClientRect() }; })
        .sort(function (a, b) { return a.r.top - b.r.top || a.r.left - b.r.left; })
        .forEach(function (c) {
          var row = rows[rows.length - 1];
          if (row && Math.abs(row[0].r.top - c.r.top) < first.height / 2) row.push(c); else rows.push([c]);
        });
      if (rows.length < 3 || rows[0].length < 3) continue;
      found.push({ box: p, rows: rows.map(function (row) { return row.sort(function (a, b) { return a.r.left - b.r.left; }).map(function (c) { return c.e; }); }) });
    }
    return found;
  }

  function look() {
    var out = [];
    out.push('Page: ' + (document.title || '(no title)') + '  size ' + innerWidth + 'x' + innerHeight);
    grids = findGrids();
    var inGrid = new Set();
    var letters = {}, legend = [];
    grids.forEach(function (g, gi) {
      var lines = g.rows.map(function (row, ri) {
        return 'row ' + (ri + 1) + ': ' + row.map(function (c) {
          inGrid.add(c);
          [].forEach.call(c.querySelectorAll('*'), function (x) { inGrid.add(x); });
          var s = getComputedStyle(c);
          var key = (typeof c.className === 'string' ? c.className : '') + '|' + s.backgroundColor;
          if (!letters[key]) {
            letters[key] = String.fromCharCode(65 + legend.length % 26);
            legend.push(letters[key] + ' = ' + ((typeof c.className === 'string' && c.className) || c.tagName.toLowerCase()) + ' ' + s.backgroundColor);
          }
          var w = words(c);
          return letters[key] + (w ? ':' + w.slice(0, 6) : '');
        }).join(' ');
      });
      out.push('BOARD ' + (gi + 1) + ' (' + g.rows.length + ' rows x ' + g.rows[0].length + ' columns). Tap a cell with r<row>c<column>' + (grids.length > 1 ? ' b' + (gi + 1) : '') + ', for example r1c1.\n' + lines.join('\n'));
    });
    if (legend.length) out.push('Cell kinds (class and colour): ' + legend.join('; '));
    els = [];
    var list = [];
    [].forEach.call(document.body ? document.body.querySelectorAll('*') : [], function (e) {
      if (els.length >= 60 || inGrid.has(e) || e.id === '__pcdot' || !visible(e) || !clickable(e)) return;
      if (grids.some(function (g) { return e === g.box || e.contains(g.box); })) return;
      var r = e.getBoundingClientRect();
      els.push(e);
      var kind = e.tagName === 'INPUT' ? 'input ' + e.type : e.tagName.toLowerCase();
      var val = (e.tagName === 'INPUT' || e.tagName === 'TEXTAREA' || e.tagName === 'SELECT') ? ' value="' + String(e.value).slice(0, 40) + '"' : '';
      list.push('#' + els.length + ' ' + kind + ' "' + (words(e) || e.id || e.className || '').toString().slice(0, 50) + '"' + val + (e.disabled ? ' (disabled)' : '') +
        ' @' + Math.round((r.left + r.width / 2) / innerWidth * 100) + '%,' + Math.round((r.top + r.height / 2) / innerHeight * 100) + '%');
    });
    if (list.length) out.push('Controls:\n' + list.join('\n'));
    var text = document.body ? document.body.innerText.replace(/[ \t]+/g, ' ').replace(/\n\s*\n+/g, '\n').trim() : '';
    out.push('Visible text:\n' + (text.slice(0, grids.length ? 300 : 900) || '(none)'));
    if (document.querySelector('canvas')) out.push('This page draws on a canvas; a picture of the canvas is attached when the AI can see pictures. Variables can be read with eval.');
    if (log.length) { out.push('Messages since the last look:\n' + log.join('\n')); log = []; }
    return out.join('\n');
  }

  // where to tap, in CSS pixels
  function point(t) {
    t = String(t).trim();
    var m = /^r\s*(\d+)\s*c\s*(\d+)(?:\s*b\s*(\d+))?$/i.exec(t), e = null;
    if (m) {
      if (!grids.length) grids = findGrids();
      var g = grids[(m[3] || 1) - 1];
      e = g && g.rows[m[1] - 1] && g.rows[m[1] - 1][m[2] - 1];
      if (!e) return { error: 'there is no cell ' + t };
    } else if ((m = /^(\d+(?:\.\d+)?)\s*%\s*,\s*(\d+(?:\.\d+)?)\s*%$/.exec(t))) {
      return show(innerWidth * m[1] / 100, innerHeight * m[2] / 100);
    } else if ((m = /^#(\d+)$/.exec(t))) {
      e = els[m[1] - 1];
      if (!e) return { error: 'there is no control ' + t + '; use look' };
    } else {
      try { e = document.querySelector(t); } catch (x) {}
      if (!e) e = [].filter.call(document.body.querySelectorAll('*'), function (x) { return visible(x) && clickable(x) && words(x).toLowerCase() === t.toLowerCase(); })[0];
      if (!e) return { error: 'nothing matches "' + t + '"; use look' };
    }
    if (!e.isConnected || !visible(e)) return { error: t + ' is not on the screen any more; use look' };
    var r = e.getBoundingClientRect();
    if (r.top < 0 || r.bottom > innerHeight || r.left < 0 || r.right > innerWidth) { e.scrollIntoView({ block: 'center', inline: 'center', behavior: 'instant' }); r = e.getBoundingClientRect(); }
    return show(r.left + r.width / 2, r.top + r.height / 2);
  }
  // a dot so the person watching sees where the AI touched
  function show(x, y) {
    var d = document.getElementById('__pcdot');
    if (!d) { d = document.createElement('div'); d.id = '__pcdot'; document.documentElement.appendChild(d); }
    d.style.cssText = 'position:fixed;z-index:2147483647;pointer-events:none;width:28px;height:28px;margin:-14px 0 0 -14px;border-radius:50%;background:rgba(255,70,90,.55);border:2px solid #fff;left:' + x + 'px;top:' + y + 'px';
    setTimeout(function () { d.style.display = 'none'; }, 700);
    return { x: x, y: y, w: innerWidth };
  }

  function type(t, value) {
    var p = point(t); if (p.error) return p.error;
    var e = document.elementFromPoint(p.x, p.y);
    if (!e || !('value' in e)) return t + ' is not a text field';
    e.focus(); e.value = value;
    e.dispatchEvent(new Event('input', { bubbles: true })); e.dispatchEvent(new Event('change', { bubbles: true }));
    return '';
  }
  function key(name, times) {
    var codes = { ArrowLeft: 37, ArrowUp: 38, ArrowRight: 39, ArrowDown: 40, Enter: 13, ' ': 32, Space: 32, Escape: 27, Backspace: 8 };
    var k = name === 'Space' ? ' ' : name;
    var code = k === ' ' ? 'Space' : k.length === 1 ? 'Key' + k.toUpperCase() : k;
    var which = codes[k] || k.toUpperCase().charCodeAt(0);
    for (var i = 0; i < Math.min(times || 1, 30); i++) ['keydown', 'keypress', 'keyup'].forEach(function (n) {
      var ev = new KeyboardEvent(n, { key: k, code: code, bubbles: true, cancelable: true });
      Object.defineProperty(ev, 'keyCode', { get: function () { return which; } });
      Object.defineProperty(ev, 'which', { get: function () { return which; } });
      (document.activeElement || document.body).dispatchEvent(ev);
    });
  }
  function run(code) {
    try { var v = (0, eval)(code); var s = typeof v === 'string' ? v : JSON.stringify(v); return 'Result: ' + String(s).slice(0, 1500); }
    catch (x) { return 'ERROR: ' + x.message; }
  }
  function picture() {
    var best = null;
    [].forEach.call(document.querySelectorAll('canvas'), function (c) { if (visible(c) && (!best || c.width * c.height > best.width * best.height)) best = c; });
    if (!best) return '';
    var k = Math.min(1, 720 / Math.max(best.width, best.height)), o = document.createElement('canvas');
    o.width = best.width * k; o.height = best.height * k;
    var g = o.getContext('2d'); g.fillStyle = '#000'; g.fillRect(0, 0, o.width, o.height);
    try { g.drawImage(best, 0, 0, o.width, o.height); return o.toDataURL('image/jpeg', 0.7); } catch (x) { return ''; }
  }
  window.__pc = { errors: function () { return errs.join('\n'); }, look: look, point: point, type: type, key: key, run: run, picture: picture };
})();
