package com.example.stealth

import org.json.JSONArray
import org.json.JSONObject

data class CtaBuckets(
    val download: Boolean = true,
    val getOffer: Boolean = true,
    val getStarted: Boolean = true,
    val buyGuarded: Boolean = false,
    val checkoutSafetyGuard: Boolean = true,
    val customKeywords: List<String> = emptyList()
)

/**
 * Bug Fix #6:
 * Recursive Shadow DOM & same-origin iframe collector + Turnstile/reCAPTCHA/hCaptcha detector
 * + EN & Bengali CTA buckets + Checkout Safety Guard + non-sensitive safe Form Fill.
 */
object AgentScriptBuilder {

    private val downloadKeywords = listOf("download", "free download", "get app", "install", "ডাউনলোড")
    private val getOfferKeywords = listOf(
        "get offer", "claim offer", "view deal", "see offer", "unlock",
        "অফার", "সংগ্রহ করুন", "এখনি সংগ্রহ করুন"
    )
    private val getStartedKeywords = listOf(
        "get started", "start now", "try free", "sign up", "learn more", "continue", "explore",
        "শুরু করুন", "দেখুন", "প্যাকেজের ভেতরে কী কী আছে দেখুন"
    )
    private val buyKeywords = listOf("buy", "buy now", "order", "pricing", "shop now", "এখনি কিনুন", "অর্ডার")

    private val safetyDenyKeywords = listOf(
        "confirm payment", "pay now", "place order", "complete purchase",
        "delete", "logout", "sign out", "cancel account", "checkout", "card number"
    )

    fun buildChallengeDetector(): String = """
        (() => {
          const collectFrames = (root, out = []) => {
            try {
              root.querySelectorAll('iframe, div').forEach(el => {
                out.push(el);
                if (el.shadowRoot) collectFrames(el.shadowRoot, out);
              });
            } catch(_){}
            return out;
          };
          const nodes = collectFrames(document);
          for (const el of nodes) {
            const src = (el.getAttribute && (el.getAttribute('src') || '')) || '';
            const cls = (typeof el.className === 'string' ? el.className : '') || '';
            const id = el.id || '';
            const hit = /challenges\.cloudflare\.com|turnstile|recaptcha|hcaptcha|arkoselabs/i.test(src + ' ' + cls + ' ' + id);
            if (hit) return JSON.stringify({ challenge: true, kind: src || cls || id });
          }
          const bodyText = (document.body && document.body.innerText || '').slice(0, 600);
          if (/verify you are human|checking your browser|just a moment/i.test(bodyText)) {
            return JSON.stringify({ challenge: true, kind: 'interstitial' });
          }
          return JSON.stringify({ challenge: false });
        })();
    """.trimIndent()

    fun buildDismissBanners(): String = """
        (() => {
          const collect = (root, sel, out = []) => {
            try {
              root.querySelectorAll(sel).forEach(el => out.push(el));
              root.querySelectorAll('*').forEach(el => {
                if (el.shadowRoot) collect(el.shadowRoot, sel, out);
                if (el.tagName === 'IFRAME') {
                  try { if (el.contentDocument) collect(el.contentDocument, sel, out); } catch(_){}
                }
              });
            } catch(_){}
            return out;
          };
          const btns = collect(document, 'button, a, [role="button"]');
          let dismissed = 0;
          for (const b of btns) {
            const t = (b.innerText || b.getAttribute('aria-label') || '').trim().toLowerCase();
            if (/^(accept|accept all|got it|ok|close|dismiss|i agree|allow|বুঝেছি|বন্ধ করুন)$/.test(t)) {
              try { b.click(); dismissed++; if (dismissed >= 2) break; } catch(_){}
            }
          }
          return JSON.stringify({ dismissed });
        })();
    """.trimIndent()

    fun buildSmoothScroll(percent: Int): String = """
        (() => {
          const total = Math.max(0, (document.documentElement.scrollHeight || document.body.scrollHeight || 0) - window.innerHeight);
          const target = Math.floor(total * ${percent.coerceIn(0, 100)} / 100);
          window.scrollTo({ top: target, behavior: 'smooth' });
          return JSON.stringify({ scrolledTo: target, total });
        })();
    """.trimIndent()

    fun buildSmartClick(buckets: CtaBuckets): String {
        val active = mutableListOf<String>()
        if (buckets.download) active.addAll(downloadKeywords)
        if (buckets.getOffer) active.addAll(getOfferKeywords)
        if (buckets.getStarted) active.addAll(getStartedKeywords)
        if (buckets.buyGuarded) active.addAll(buyKeywords)
        active.addAll(buckets.customKeywords.filter { it.isNotBlank() }.map { it.trim().lowercase() })

        val kwJson = JSONArray(active.distinct()).toString()
        val denyJson = JSONArray(if (buckets.checkoutSafetyGuard) safetyDenyKeywords else emptyList<String>()).toString()

        return """
            (() => {
              const keywords = $kwJson;
              const denies = $denyJson;
              const collect = (root, sel, out = []) => {
                try {
                  root.querySelectorAll(sel).forEach(el => out.push(el));
                  root.querySelectorAll('*').forEach(el => {
                    if (el.shadowRoot) collect(el.shadowRoot, sel, out);
                    if (el.tagName === 'IFRAME') {
                      try { if (el.contentDocument) collect(el.contentDocument, sel, out); } catch(_){}
                    }
                  });
                } catch(_){}
                return out;
              };
              const els = collect(document, 'a, button, [role="button"], input[type="submit"]');
              for (const el of els) {
                const href = (el.getAttribute && (el.getAttribute('href') || '')) || '';
                if (/^(mailto:|tel:|sms:|javascript:|intent:|whatsapp:|tg:)/i.test(href.trim())) continue;
                const txt = ((el.innerText || el.value || el.getAttribute('aria-label') || '') + '').trim();
                if (!txt || txt.length > 90) continue;
                const lower = txt.toLowerCase();
                if (denies.some(d => lower.includes(d))) continue;
                if (keywords.some(k => lower.includes(k.toLowerCase()))) {
                  try { el.scrollIntoView({ behavior: 'smooth', block: 'center' }); } catch(_){}
                  try { el.click(); return JSON.stringify({ clicked: true, label: txt.slice(0, 60) }); } catch(_){}
                }
              }
              return JSON.stringify({ clicked: false, label: '' });
            })();
        """.trimIndent()
    }

    fun buildSafeSearchFill(query: String): String {
        val q = JSONObject.quote(query)
        return """
            (() => {
              const inputs = document.querySelectorAll('input[type="search"], input[name*="q"], input[name*="search"], input[placeholder*="search" i]');
              for (const inp of inputs) {
                const t = (inp.type || '').toLowerCase();
                const n = (inp.name || '').toLowerCase();
                if (/password|cc|cvv|card|bank|ssn|otp/.test(t + ' ' + n)) continue;
                inp.focus();
                inp.value = $q;
                inp.dispatchEvent(new Event('input', { bubbles: true }));
                inp.dispatchEvent(new Event('change', { bubbles: true }));
                return JSON.stringify({ filled: true, term: $q });
              }
              return JSON.stringify({ filled: false });
            })();
        """.trimIndent()
    }

    fun buildExtractSummary(): String = """
        (() => {
          const title = (document.title || '').trim();
          const h1 = ((document.querySelector('h1') && document.querySelector('h1').innerText) || '').trim().slice(0, 120);
          const links = document.querySelectorAll('a[href]').length;
          return JSON.stringify({ title, h1, links, url: location.href });
        })();
    """.trimIndent()
}
