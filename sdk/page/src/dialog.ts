import type { Step } from "@moksha/contracts";

/**
 * Capture the page before opening a confirmation. Append step to a command and
 * call accepts in its guard. The caller must bind the new dialog to the subject
 * of the original gesture and still verify the result independently.
 */
export function dialogAction(doc: Document, label: string, belongs: (dialog: Element) => boolean) {
  if (!label.trim()) throw new Error("A dialog action needs a label");
  const modal = '[role="dialog"],[role="alertdialog"],dialog[open]';
  const controls = 'button,[role="button"]';
  const before = new Set(doc.querySelectorAll(modal));
  const step: Step = {
    op: "click", timeoutMs: 3000,
    target: { css: `:is(${modal}) :is(${controls})`, text: label, exact: true, strict: true },
  };
  const visible = (node: Element) => {
    if (!node.isConnected || node.closest('[hidden],[inert],[aria-hidden="true"]')) return false;
    const box = node.getBoundingClientRect();
    return box.width > 0 && box.height > 0 && doc.defaultView?.getComputedStyle(node).visibility === "visible";
  };
  let used = false;
  return {
    step,
    accepts(element: Element | null): boolean {
      if (used || !element || element.ownerDocument !== doc || !element.matches(controls) ||
          element.closest(':disabled,[aria-disabled="true"]') || !visible(element) ||
          element.textContent?.trim() !== label) return false;
      const dialogs = [...doc.querySelectorAll(modal)].filter(visible);
      const dialog = element.closest(modal);
      if (!dialog || before.has(dialog) || dialogs.length !== 1 || dialogs[0] !== dialog || !belongs(dialog)) return false;
      const matches = [...dialog.querySelectorAll(controls)].filter(node => node.textContent?.trim() === label && visible(node));
      if (matches.length !== 1 || matches[0] !== element) return false;
      used = true;
      return true;
    },
  };
}
