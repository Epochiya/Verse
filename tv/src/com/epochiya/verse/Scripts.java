package com.epochiya.verse;

/** JavaScript Verse injects into pages. Kept small and dependency-free. */
final class Scripts {
    private Scripts() {
    }

    /** Do Not Track and Global Privacy Control, as seen by page scripts. */
    static final String PRIVACY_SIGNALS =
            "(function(){try{"
                    + "Object.defineProperty(Navigator.prototype,'doNotTrack',{get:function(){return '1'},configurable:true});"
                    + "Object.defineProperty(Navigator.prototype,'globalPrivacyControl',{get:function(){return true},configurable:true});"
                    + "}catch(e){}})();";

    /**
     * YouTube serves ads from its own servers, so blocking hosts isn't enough. This strips the ad fields out of
     * the player data before the player reads them (the same idea as uBlock Origin's json-prune), and as a
     * last resort skips any ad that still starts playing.
     */
    static final String YOUTUBE =
            "(function(){if(window.__verseYt)return;window.__verseYt=1;"
                    + "var KEYS=['adPlacements','playerAds','adSlots','adBreakHeartbeatParams','adBreakParams'];"
                    + "function prune(o){if(!o||typeof o!=='object')return o;"
                    + " for(var i=0;i<KEYS.length;i++){if(KEYS[i] in o){try{delete o[KEYS[i]]}catch(e){}}}"
                    + " if(o.playerResponse)prune(o.playerResponse);"
                    + " if(o.response&&o.response.playerResponse)prune(o.response.playerResponse);return o;}"
                    + "var jp=JSON.parse;JSON.parse=function(){return prune(jp.apply(this,arguments));};"
                    + "var f=window.fetch;if(f){window.fetch=function(){var a=arguments;return f.apply(this,a).then(function(r){"
                    + " try{var u=(a[0]&&a[0].url)||String(a[0]);if(/\\/youtubei\\/v1\\/(player|next|browse|reel)/.test(u)){"
                    + "  return r.clone().text().then(function(t){return new Response(JSON.stringify(prune(jp(t))),"
                    + "   {status:r.status,statusText:r.statusText,headers:r.headers});});}}catch(e){}return r;});};}"
                    + "var xo=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(m,u){this.__u=u;return xo.apply(this,arguments);};"
                    + "['ytInitialPlayerResponse','ytInitialData'].forEach(function(k){var v=window[k];"
                    + " try{Object.defineProperty(window,k,{configurable:true,get:function(){return v},set:function(n){v=prune(n)}});}catch(e){}"
                    + " if(v)prune(v);});"
                    + "setInterval(function(){var p=document.querySelector('.ad-showing');var v=document.querySelector('video');"
                    + " if(p&&v){v.muted=true;if(isFinite(v.duration)&&v.duration>0)v.currentTime=v.duration;}"
                    + " document.querySelectorAll('.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button,.ytp-ad-overlay-close-button')"
                    + "  .forEach(function(b){b.click()});"
                    + " document.querySelectorAll('ytd-ad-slot-renderer,ytd-in-feed-ad-layout-renderer,ytd-promoted-sparkles-web-renderer,"
                    + "ytd-banner-promo-renderer,#masthead-ad,ytd-player-legacy-desktop-watch-ads-renderer,.ytd-merch-shelf-renderer,"
                    + "ytm-promoted-sparkles-web-renderer,ad-slot-renderer').forEach(function(e){e.remove()});"
                    + "},250);})();";

    /** Adds a stylesheet (cosmetic filters) to the page, replacing the previous one. */
    static String injectCss(String css) {
        return "(function(){var s=document.getElementById('__verse_css');if(!s){s=document.createElement('style');"
                + "s.id='__verse_css';(document.head||document.documentElement).appendChild(s);}s.textContent="
                + quote(css) + ";})();";
    }

    /** Types text into whatever field has focus, firing the events sites listen for. */
    static String typeText(String text) {
        return "(function(){var e=document.activeElement;if(!e)return;var t=" + quote(text) + ";"
                + "if(e.isContentEditable){document.execCommand('insertText',false,t);return;}"
                + "if('value' in e){var s=e.selectionStart||e.value.length;e.value=e.value.slice(0,s)+t+e.value.slice(e.selectionEnd||s);"
                + "e.selectionStart=e.selectionEnd=s+t.length;e.dispatchEvent(new Event('input',{bubbles:true}));}})();";
    }

    static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '<': b.append("\\u003c"); break;
                default:
                    if (c < 0x20 || c == 0x2028 || c == 0x2029) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.append('"').toString();
    }
}
