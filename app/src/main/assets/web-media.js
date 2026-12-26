// TorrTV, обикновените уеб сайтове (не българските): намира видеото и по съдържанието, не само по адреса.
// Плейлистите (HLS #EXTM3U, DASH <MPD) често идват от адреси без .m3u8 (…/playlist, …/source?id=…, .txt, .png):
// тогава се познават по заглавката Content-Type или по първите байтове на отговора. Видео файл без разширение
// се познава по <video>, по-дълго от 10 минути (не реклама). Казва и кога видеото в страницата наистина тръгне -
// за подредбата на сайтовете. Отговорите не се променят и нищо не се праща навън.
(function () {
    if (window.__torrtvMedia) return;
    window.__torrtvMedia = true;
    var seen = {}, count = 0, played = false;

    function abs(u) {
        try { return new URL(String(u), location.href).href; } catch (e) { return ''; }
    }
    function report(u, kind) {
        u = abs(u);
        if (!/^https?:/i.test(u) || seen[u] || count >= 40) return;
        seen[u] = 1;
        count++;
        console.info('TORRTV_MEDIA:' + JSON.stringify({url: u, kind: kind, page: location.href}));
    }
    function byType(t) {
        t = String(t || '').toLowerCase();
        if (t.indexOf('mpegurl') >= 0) return 1;
        if (t.indexOf('dash+xml') >= 0) return 3;
        return 0;
    }
    // Само истински плейлист за видео (с качества или парчета), не каквото и да е .m3u.
    function byText(s) {
        if (!s) return 0;
        s = String(s).replace(/^[\uFEFF\s]+/, '');
        if (s.slice(0, 7) === '#EXTM3U') return /#EXT-X-(STREAM-INF|TARGETDURATION)/.test(s) ? 1 : 0;
        if (/<MPD[\s>]/.test(s.slice(0, 4000))) return 3;
        return 0;
    }
    function bytesText(b) {
        try {
            if (!(b instanceof Uint8Array)) b = new Uint8Array(b);
            var n = Math.min(4096, b.length), s = '';
            for (var i = 0; i < n; i++) s += String.fromCharCode(b[i]);
            return s;
        } catch (e) { return ''; }
    }

    var X = window.XMLHttpRequest;
    if (X && X.prototype && X.prototype.open && X.prototype.send) {
        var open = X.prototype.open, send = X.prototype.send;
        X.prototype.open = function (m, u) {
            try { this.__torrtvUrl = u; } catch (e) {}
            return open.apply(this, arguments);
        };
        X.prototype.send = function () {
            var x = this;
            try {
                x.addEventListener('load', function () {
                    try {
                        if (x.status < 200 || x.status >= 300) return;
                        var u = x.responseURL || x.__torrtvUrl, k = byType(x.getResponseHeader('content-type'));
                        if (!k) {
                            var rt = x.responseType;
                            if (rt === '' || rt === 'text') k = byText(String(x.responseText || '').slice(0, 4096));
                            else if (rt === 'arraybuffer' && x.response && x.response.byteLength < 4e6) k = byText(bytesText(x.response));
                        }
                        if (k) report(u, k);
                    } catch (e) {}
                });
            } catch (e) {}
            return send.apply(this, arguments);
        };
    }

    var F = window.fetch;
    if (typeof F === 'function') {
        window.fetch = function () {
            var p = F.apply(this, arguments);
            try {
                p.then(function (r) {
                    try {
                        if (!r || !r.ok || !r.url) return;
                        var k = byType(r.headers.get('content-type'));
                        if (k) { report(r.url, k); return; }
                        var t = String(r.headers.get('content-type') || '').toLowerCase();
                        var len = +(r.headers.get('content-length') || 0);
                        // Парчетата видео и картинките не се четат: само малки отговори, които може да са плейлист.
                        if (len > 4e6 || /^(video|audio|image|font)\//.test(t)) return;
                        var c = r.clone();
                        if (!c.body || !c.body.getReader) return;
                        var rd = c.body.getReader();
                        rd.read().then(function (res) {
                            try { rd.cancel(); } catch (e) {}
                            if (res && res.value) {
                                var k2 = byText(bytesText(res.value));
                                if (k2) report(r.url, k2);
                            }
                        }, function () {});
                    } catch (e) {}
                }, function () {});
            } catch (e) {}
            return p;
        };
    }

    // Видео файл без разширение: адресът на <video>, щом се разбере, че е дълго.
    document.addEventListener('loadedmetadata', function (e) {
        try {
            var v = e.target;
            if (!v || v.tagName !== 'VIDEO') return;
            var s = v.currentSrc || v.src || '';
            if (/^https?:/i.test(s) && v.duration >= 600 && v.duration !== Infinity) report(s, 2);
        } catch (er) {}
    }, true);

    // Видеото в страницата тръгна (самият филм, не реклама).
    document.addEventListener('playing', function (e) {
        try {
            var v = e.target;
            if (played || !v || v.tagName !== 'VIDEO' || !(v.duration >= 300)) return;
            played = true;
            console.info('TORRTV_PLAYING:' + JSON.stringify({d: v.duration === Infinity ? 0 : Math.round(v.duration), page: location.href}));
        } catch (er) {}
    }, true);
})();
