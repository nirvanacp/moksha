import type { Step } from "@moksha/contracts";
import { isVisible } from "./read.js";

/**
 * Prepare a single submit gesture for a form that can replace its field after input.
 * The caller rechecks the resource and reply target in belongs. Only use this for
 * forms where filling does not itself submit. Check the server result separately.
 */
export function formAction(doc: Document, label: string, value: string,
  field: () => HTMLTextAreaElement | HTMLInputElement | null,
  belongs: (input: HTMLTextAreaElement | HTMLInputElement) => boolean) {
  if (!label.trim() || !value) throw new Error("A form action needs a label and a value");
  const controls = 'button,[role="button"]';
  const step: Step = {
    op: "click", timeoutMs: 3000,
    target: { css: 'form button,form [role="button"]', text: label, exact: true, strict: true },
  };
  const available = (node: Element) => node.ownerDocument === doc && node.isConnected &&
    !node.closest(':disabled,[hidden],[inert],[aria-disabled="true"],[aria-hidden="true"]') && isVisible(node);
  let used = false;
  return {
    step,
    accepts(element: Element | null): boolean {
      if (used || !element || !available(element)) return false;
      const input = field();
      if (!input || !available(input) || input.readOnly || input.value !== value || !input.form ||
          input.form !== element.closest("form") || !input.form.contains(input) ||
          (element.localName === "button" && (element as HTMLButtonElement).form !== input.form)) return false;
      const choices = [...input.form.querySelectorAll(controls)].filter(node => node.textContent?.trim() === label && available(node));
      if (choices.length !== 1 || choices[0] !== element || !belongs(input)) return false;
      used = true;
      return true;
    },
  };
}
