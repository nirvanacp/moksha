import type { BridgeObject } from "./bridge.js";

const CURRENT = '{"type":"moksha.';
const LEGACY = '{"type":"hacklet.';

const reprefix = (text: string, from: string, to: string) => text.startsWith(from) ? to + text.slice(from.length) : text;

/**
 * Takes the bridge and network objects of Moksha 0.10.0 and earlier out of `scope`, so website
 * scripts never find them. A Lite applet can meet such a Moksha until the user updates it. The
 * returned bridge speaks the current message names.
 */
export function takeLegacyBridge<Net>(scope: object): { bridge?: BridgeObject; net?: Net } {
  const names = scope as { __hackletBridge?: BridgeObject; __hackletNet?: Net };
  const old = names.__hackletBridge;
  const net = names.__hackletNet;
  try { delete names.__hackletBridge; } catch { names.__hackletBridge = undefined; }
  try { delete names.__hackletNet; } catch { names.__hackletNet = undefined; }
  if (!old) return { net };
  return {
    net,
    bridge: {
      postMessage(message) { old.postMessage(typeof message === "string" ? reprefix(message, CURRENT, LEGACY) : message); },
      addEventListener(type, listener) {
        old.addEventListener(type, ({ data }) => listener({ data: typeof data === "string" ? reprefix(data, LEGACY, CURRENT) : data }));
      },
    },
  };
}
