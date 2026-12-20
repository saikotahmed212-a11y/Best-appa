package com.example.stealth

import com.example.vpn.ProxyProtocol
import org.json.JSONObject
import java.util.TimeZone

data class StealthOptions(
    val timezoneId: String = "UTC",
    val locale: String = "en-US",
    val keepPageVisible: Boolean = true,
    val canvasAudioNoise: Boolean = true,
    val blockWidevineDrm: Boolean = true,
    val spoofGeolocation: Boolean = false,
    val geoLat: Double = 40.7128,
    val geoLon: Double = -74.0060,
    val proxyProtocol: ProxyProtocol = ProxyProtocol.SOCKS5,
    val blockSendBeaconDuringHold: Boolean = false
)

/**
 * Layers 4, 13–19 + Bug Fix #4:
 * Generates the document_start JS fortress consuming ALL DeviceProfile fields:
 *  - WeakMap-backed markNative(fn, name) preserving Function.prototype.toString() = [native code]
 *  - WebRTC / RTCDataChannel / RTCSessionDescription stub (iceServers: [])
 *  - WebGPU (navigator.gpu.requestAdapter) adapter.info masking
 *  - Battery, DeviceMotion/Orientation, Accelerometer/Gyro/Mag/AmbientLight, BT/USB/HID/Serial/NFC/MIDI/Vibrate/WakeLock
 *  - MediaDevices empty / getUserMedia NotAllowedError / Clipboard read lock / Widevine DRM guard
 *  - navigator.connection, navigator.storage.estimate, performance.memory (Chrome only), speechSynthesis.getVoices
 *  - Coherent window.chrome, screen.orientation.type, matchMedia (pointer/hover/prefers-color-scheme)
 *  - Deterministic per-round Canvas & AudioContext micro-noise (toggleable!)
 *  - PaymentRequest, Topics API, SharedStorage, Protected Audience, navigator.credentials isolation
 *  - IP-Synced Timezone (Intl + DST-aware getTimezoneOffset), Locale, Keep Page Visible
 */
object StealthScriptBuilder {

    fun build(profile: DeviceProfile, options: StealthOptions): String {
        val tzOffsetMinutes = computeUtcOffsetMinutesWest(options.timezoneId)
        val langPrimary = options.locale.ifBlank { "en-US" }
        val langShort = langPrimary.substringBefore('-').ifBlank { "en" }
        val langsJson = JSONObject.quote(langPrimary) + "," + JSONObject.quote(langShort)

        val isMobileProxy = options.proxyProtocol == ProxyProtocol.SOCKS5
        val connType = if (isMobileProxy) "cellular" else "ethernet"
        val connEff = "4g"
        val connRtt = if (isMobileProxy) 65 else 35
        val connDown = if (isMobileProxy) 14.5 else 42.0

        val q = { s: String -> JSONObject.quote(s) }
        val chUaBlock = if (profile.secChUa != null) {
            """
            const uad = {
              brands: [
                { brand: 'Not(A:Brand', version: '99' },
                { brand: ${q(if (profile.browserFamily == BrowserFamily.EDGE) "Microsoft Edge" else "Google Chrome")}, version: ${q(profile.browserVersion.substringBefore('.'))} },
                { brand: 'Chromium', version: ${q(profile.browserVersion.substringBefore('.'))} }
              ],
              mobile: ${profile.isMobile},
              platform: ${q(profile.secChUaPlatform?.replace("\"", "") ?: "")},
              getHighEntropyValues: markNative(async function getHighEntropyValues(hints) {
                return {
                  architecture: ${q(if (profile.osFamily == OsFamily.ANDROID) "arm" else if (profile.osFamily == OsFamily.MACOS) "arm" else "x86")},
                  bitness: '64',
                  brands: this.brands,
                  fullVersionList: this.brands.map(b => ({ brand: b.brand, version: b.brand === 'Not(A:Brand' ? '99.0.0.0' : ${q(profile.browserVersion)} })),
                  mobile: ${profile.isMobile},
                  model: '',
                  platform: this.platform,
                  platformVersion: ${q(profile.secChUaPlatformVersion?.replace("\"", "") ?: "10.0.0")},
                  uaFullVersion: ${q(profile.browserVersion)}
                };
              }, 'getHighEntropyValues'),
              toJSON: markNative(function toJSON() {
                return { brands: this.brands, mobile: this.mobile, platform: this.platform };
              }, 'toJSON')
            };
            defineGetter(Navigator.prototype, 'userAgentData', () => uad);
            """.trimIndent()
        } else {
            "defineGetter(Navigator.prototype, 'userAgentData', () => undefined);"
        }

        val chromeObjBlock = if (profile.includeWindowChrome) {
            """
            if (!window.chrome) {
              Object.defineProperty(window, 'chrome', {
                value: {
                  runtime: { id: undefined, connect: markNative(function connect(){}, 'connect'), sendMessage: markNative(function sendMessage(){}, 'sendMessage') },
                  app: { isInstalled: false, InstallState: { DISABLED: 'disabled', INSTALLED: 'installed', NOT_INSTALLED: 'not_installed' } },
                  loadTimes: markNative(function loadTimes(){ return {}; }, 'loadTimes'),
                  csi: markNative(function csi(){ return { pageT: performance.now(), tran: 15 }; }, 'csi')
                },
                writable: false, configurable: true, enumerable: true
              });
            }
            """.trimIndent()
        } else {
            "try { delete window.chrome; } catch(_){} defineGetter(window, 'chrome', () => undefined);"
        }

        val perfMemBlock = if (profile.includePerformanceMemory) {
            val memBytes = (profile.deviceMemoryGb.coerceIn(4, 32).toLong() * 256L * 1024L * 1024L)
            """
            if (window.performance) {
              const fakeMem = Object.freeze({ jsHeapSizeLimit: $memBytes, totalJSHeapSize: ${memBytes / 4}, usedJSHeapSize: ${memBytes / 6} });
              defineGetter(Performance.prototype, 'memory', () => fakeMem);
            }
            """.trimIndent()
        } else {
            "if (window.performance) { defineGetter(Performance.prototype, 'memory', () => undefined); }"
        }

        val widevineBlock = if (options.blockWidevineDrm) {
            """
            if (navigator.requestMediaKeySystemAccess) {
              const blockedDrm = markNative(async function requestMediaKeySystemAccess() {
                throw new DOMException('DRM probe blocked by privacy guard', 'NotSupportedError');
              }, 'requestMediaKeySystemAccess');
              try { Object.defineProperty(Navigator.prototype, 'requestMediaKeySystemAccess', { value: blockedDrm, configurable: true }); } catch(_){}
            }
            """.trimIndent()
        } else ""

        val noiseBlock = if (options.canvasAudioNoise) {
            """
            let _seed = ${(profile.seed and 0x7FFFFFFFL)};
            const _rand = () => { _seed = (_seed * 1664525 + 1013904223) & 0x7FFFFFFF; return (_seed / 0x7FFFFFFF); };
            if (typeof CanvasRenderingContext2D !== 'undefined') {
              const _origGetImageData = CanvasRenderingContext2D.prototype.getImageData;
              CanvasRenderingContext2D.prototype.getImageData = markNative(function getImageData(x, y, w, h) {
                const img = _origGetImageData.call(this, x, y, w, h);
                const d = img.data;
                const step = Math.max(4, Math.floor(d.length / 64) & ~3);
                for (let i = 0; i < d.length; i += step) {
                  const delta = (_rand() > 0.5 ? 1 : -1);
                  d[i] = Math.max(0, Math.min(255, d[i] + delta));
                }
                return img;
              }, 'getImageData');
            }
            if (typeof AudioBuffer !== 'undefined') {
              const _origChan = AudioBuffer.prototype.getChannelData;
              AudioBuffer.prototype.getChannelData = markNative(function getChannelData(ch) {
                const arr = _origChan.call(this, ch);
                if (arr && arr.length > 0 && !arr._apNoised) {
                  const step = Math.max(1, Math.floor(arr.length / 32));
                  for (let i = 0; i < arr.length; i += step) { arr[i] = arr[i] + ((_rand() - 0.5) * 1e-7); }
                  try { Object.defineProperty(arr, '_apNoised', { value: true }); } catch(_){}
                }
                return arr;
              }, 'getChannelData');
            }
            """.trimIndent()
        } else ""

        val visibleBlock = if (options.keepPageVisible) {
            """
            defineGetter(Document.prototype, 'hidden', () => false);
            defineGetter(Document.prototype, 'visibilityState', () => 'visible');
            Document.prototype.hasFocus = markNative(function hasFocus() { return true; }, 'hasFocus');
            const _origAdd = EventTarget.prototype.addEventListener;
            EventTarget.prototype.addEventListener = markNative(function addEventListener(type, listener, opts) {
              if (type === 'visibilitychange' || type === 'webkitvisibilitychange') return;
              return _origAdd.call(this, type, listener, opts);
            }, 'addEventListener');
            """.trimIndent()
        } else ""

        val geoBlock = if (options.spoofGeolocation) {
            """
            if (navigator.geolocation) {
              navigator.geolocation.getCurrentPosition = markNative(function getCurrentPosition(ok) {
                if (typeof ok === 'function') ok({ coords: { latitude: ${options.geoLat}, longitude: ${options.geoLon}, accuracy: 45, altitude: null, heading: null, speed: null }, timestamp: Date.now() });
              }, 'getCurrentPosition');
            }
            """.trimIndent()
        } else {
            """
            if (navigator.geolocation) {
              navigator.geolocation.getCurrentPosition = markNative(function getCurrentPosition(_, err) {
                if (typeof err === 'function') err({ code: 1, message: 'Geolocation denied' });
              }, 'getCurrentPosition');
            }
            """.trimIndent()
        }

        val viewportScript = if (profile.isDesktop) {
            """
            const ensureDesktopMeta = () => {
              let m = document.querySelector('meta[name="viewport"]');
              if (!m && document.head) { m = document.createElement('meta'); m.name = 'viewport'; document.head.appendChild(m); }
              if (m) m.setAttribute('content', 'width=${profile.screenWidth}, initial-scale=1.0');
            };
            if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', ensureDesktopMeta); else ensureDesktopMeta();
            """.trimIndent()
        } else ""

        return """
        (() => {
          'use strict';
          if (window.__apV7Installed) return;
          window.__apV7Installed = true;

          // Layer 17: WeakMap-backed native Function.prototype.toString() stealth
          const nativeNames = new WeakMap();
          const origToString = Function.prototype.toString;
          const patchedToString = function toString() {
            if (nativeNames.has(this)) return 'function ' + nativeNames.get(this) + '() { [native code] }';
            return origToString.call(this);
          };
          nativeNames.set(patchedToString, 'toString');
          try { Object.defineProperty(Function.prototype, 'toString', { value: patchedToString, writable: true, configurable: true }); } catch(_){}
          const markNative = (fn, name) => {
            try { nativeNames.set(fn, name); Object.defineProperty(fn, 'name', { value: name, configurable: true }); } catch(_){}
            return fn;
          };
          const defineGetter = (obj, prop, getter) => {
            if (!obj) return;
            try {
              const g = markNative(getter, 'get ' + prop);
              Object.defineProperty(obj, prop, { get: g, configurable: true, enumerable: true });
            } catch(_){}
          };

          // Identity / Screen / Hardware
          defineGetter(Navigator.prototype, 'userAgent', () => ${q(profile.userAgent)});
          defineGetter(Navigator.prototype, 'platform', () => ${q(profile.platform)});
          defineGetter(Navigator.prototype, 'maxTouchPoints', () => ${profile.maxTouchPoints});
          defineGetter(Navigator.prototype, 'hardwareConcurrency', () => ${profile.hardwareConcurrency});
          defineGetter(Navigator.prototype, 'deviceMemory', () => ${profile.deviceMemoryGb});
          defineGetter(Navigator.prototype, 'language', () => ${q(langPrimary)});
          defineGetter(Navigator.prototype, 'languages', () => Object.freeze([$langsJson]));
          defineGetter(Navigator.prototype, 'webdriver', () => false);
          defineGetter(Screen.prototype, 'width', () => ${profile.screenWidth});
          defineGetter(Screen.prototype, 'height', () => ${profile.screenHeight});
          defineGetter(Screen.prototype, 'availWidth', () => ${profile.screenWidth});
          defineGetter(Screen.prototype, 'availHeight', () => ${profile.screenHeight - (if (profile.isDesktop) 40 else 0)});
          defineGetter(window, 'devicePixelRatio', () => ${profile.dpr});
          try {
            if (screen.orientation) {
              defineGetter(ScreenOrientation.prototype, 'type', () => ${q(profile.orientationType)});
            }
          } catch(_){}

          // Match pointer / hover media queries
          if (window.matchMedia) {
            const _origMM = window.matchMedia;
            window.matchMedia = markNative(function matchMedia(query) {
              const qStr = String(query || '').toLowerCase();
              if (${profile.isDesktop} && (qStr.includes('pointer: coarse') || qStr.includes('hover: none'))) {
                return { matches: false, media: query, onchange: null, addListener: markNative(()=>{},'addListener'), removeListener: markNative(()=>{},'removeListener'), addEventListener: markNative(()=>{},'addEventListener'), removeEventListener: markNative(()=>{},'removeEventListener') };
              }
              return _origMM.call(this, query);
            }, 'matchMedia');
          }

          $chUaBlock
          $chromeObjBlock
          $perfMemBlock

          // Layer 4: Safe WebRTC / RTCDataChannel / RTCSessionDescription stub
          const FakeRTC = markNative(function RTCPeerConnection() {
            this.iceConnectionState = 'closed';
            this.createDataChannel = markNative(function createDataChannel(){ return {}; }, 'createDataChannel');
            this.createOffer = markNative(async function createOffer(){ return { type: 'offer', sdp: '' }; }, 'createOffer');
            this.setLocalDescription = markNative(async function setLocalDescription(){}, 'setLocalDescription');
            this.close = markNative(function close(){}, 'close');
          }, 'RTCPeerConnection');
          try {
            window.RTCPeerConnection = FakeRTC;
            window.webkitRTCPeerConnection = FakeRTC;
            window.RTCDataChannel = markNative(function RTCDataChannel(){}, 'RTCDataChannel');
            window.RTCSessionDescription = markNative(function RTCSessionDescription(){}, 'RTCSessionDescription');
          } catch(_){}

          // Layer 13: WebGL & WebGPU hardware leak masking
          const patchGl = (proto) => {
            if (!proto || !proto.getParameter) return;
            const orig = proto.getParameter;
            proto.getParameter = markNative(function getParameter(p) {
              if (p === 37445) return ${q(profile.webglVendor)};
              if (p === 37446) return ${q(profile.webglRenderer)};
              return orig.call(this, p);
            }, 'getParameter');
          };
          patchGl(window.WebGLRenderingContext && WebGLRenderingContext.prototype);
          patchGl(window.WebGL2RenderingContext && WebGL2RenderingContext.prototype);

          if (navigator.gpu && navigator.gpu.requestAdapter) {
            navigator.gpu.requestAdapter = markNative(async function requestAdapter() {
              return {
                info: Object.freeze({
                  vendor: ${q(profile.webgpuVendor)},
                  architecture: ${q(profile.webgpuArch)},
                  device: ${q(profile.webgpuDescription)},
                  description: ${q(profile.webgpuDescription)}
                }),
                features: new Set(),
                limits: {},
                requestDevice: markNative(async function requestDevice(){ return null; }, 'requestDevice')
              };
            }, 'requestAdapter');
          }

          // Layer 14: Sensors, Battery, Radios, Vibrate, WakeLock isolation
          if (navigator.getBattery) {
            navigator.getBattery = markNative(async function getBattery() {
              return { charging: true, chargingTime: 0, dischargingTime: Infinity, level: 1.0, addEventListener: markNative(()=>{},'addEventListener') };
            }, 'getBattery');
          }
          ['bluetooth','usb','hid','serial','nfc','wakeLock'].forEach(k => defineGetter(Navigator.prototype, k, () => undefined));
          if (navigator.requestMIDIAccess) {
            navigator.requestMIDIAccess = markNative(async function requestMIDIAccess(){ throw new DOMException('Blocked', 'SecurityError'); }, 'requestMIDIAccess');
          }
          if (navigator.vibrate) {
            navigator.vibrate = markNative(function vibrate(){ return false; }, 'vibrate');
          }
          ['Accelerometer','Gyroscope','Magnetometer','AmbientLightSensor'].forEach(s => { try { window[s] = undefined; } catch(_){} });

          // Layer 15: Camera/Mic, Clipboard, DRM
          if (navigator.mediaDevices) {
            navigator.mediaDevices.enumerateDevices = markNative(async function enumerateDevices(){ return []; }, 'enumerateDevices');
            navigator.mediaDevices.getUserMedia = markNative(async function getUserMedia(){ throw new DOMException('Permission denied', 'NotAllowedError'); }, 'getUserMedia');
          }
          if (navigator.clipboard) {
            navigator.clipboard.read = markNative(async function read(){ throw new DOMException('Clipboard blocked', 'NotAllowedError'); }, 'read');
            navigator.clipboard.readText = markNative(async function readText(){ throw new DOMException('Clipboard blocked', 'NotAllowedError'); }, 'readText');
          }
          $widevineBlock
          $geoBlock

          // Layer 16: NetworkInfo, Storage Quota, SpeechSynthesis voices
          defineGetter(Navigator.prototype, 'connection', () => Object.freeze({
            type: ${q(connType)}, effectiveType: ${q(connEff)}, rtt: $connRtt, downlink: $connDown, saveData: false,
            addEventListener: markNative(()=>{},'addEventListener'), removeEventListener: markNative(()=>{},'removeEventListener')
          }));
          if (navigator.storage && navigator.storage.estimate) {
            navigator.storage.estimate = markNative(async function estimate() {
              return { quota: 12884901888, usage: 24117248 };
            }, 'estimate');
          }
          if (window.speechSynthesis && speechSynthesis.getVoices) {
            speechSynthesis.getVoices = markNative(function getVoices(){ return []; }, 'getVoices');
          }

          // Layer 18: Seeded Canvas & Audio micro-noise
          $noiseBlock

          // Layer 19: Payment, Topics, SharedStorage, Protected Audience, Credentials
          try { delete window.PaymentRequest; } catch(_){}
          try { document.browsingTopics = markNative(async function browsingTopics(){ return []; }, 'browsingTopics'); } catch(_){}
          defineGetter(Navigator.prototype, 'sharedStorage', () => undefined);
          ['joinAdInterestGroup','runAdAuction','leaveAdInterestGroup'].forEach(fn => {
            if (navigator[fn]) try { navigator[fn] = markNative(async function(){ return undefined; }, fn); } catch(_){}
          });
          if (navigator.credentials) {
            navigator.credentials.get = markNative(async function get(){ return null; }, 'get');
          }

          // IP-Synced Timezone (Intl + DST Date.getTimezoneOffset)
          const _origResolved = Intl.DateTimeFormat.prototype.resolvedOptions;
          Intl.DateTimeFormat.prototype.resolvedOptions = markNative(function resolvedOptions() {
            const opts = _origResolved.call(this);
            opts.timeZone = ${q(options.timezoneId)};
            return opts;
          }, 'resolvedOptions');
          Date.prototype.getTimezoneOffset = markNative(function getTimezoneOffset() {
            return $tzOffsetMinutes;
          }, 'getTimezoneOffset');

          $visibleBlock
          $viewportScript
        })();
        """.trimIndent()
    }

    private fun computeUtcOffsetMinutesWest(tzId: String): Int {
        return runCatching {
            val tz = TimeZone.getTimeZone(tzId)
            -(tz.getOffset(System.currentTimeMillis()) / 60_000)
        }.getOrDefault(0)
    }
}
