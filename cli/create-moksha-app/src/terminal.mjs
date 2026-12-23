// The questions and their drawing. Each question redraws itself in place while it is open and
// shrinks to one answered line afterwards.
import { emitKeypressEvents } from 'node:readline';
import { styleText } from 'node:util';

export class Cancelled extends Error {}

const { stdin, stdout } = process;
const unicode = process.env.TERM !== 'linux' && (process.platform !== 'win32' || Boolean(process.env.WT_SESSION || process.env.TERM_PROGRAM));
const glyph = unicode
  ? { open: '◆', done: '◇', bar: '│', end: '└', on: '●', off: '○', error: '▲', cross: '■' }
  : { open: '*', done: 'o', bar: '|', end: '-', on: '(x)', off: '( )', error: '!', cross: 'x' };

/** Colours text, unless the output is not a terminal or NO_COLOR is set. */
export const paint = (style, text) => styleText(style, text, { stream: stdout });
const accent = text => paint('cyan', text), dim = text => paint('dim', text);

const wide = /[\u1100-\u115f\u2e80-\ua4cf\uac00-\ud7a3\uf900-\ufaff\ufe30-\ufe6f\uff00-\uff60\uffe0-\uffe6]|\p{Extended_Pictographic}/u;
const cells = char => wide.test(char) ? 2 : /\p{Mark}/u.test(char) ? 0 : 1;

/** Cuts styled text to `limit` columns. A wrapped line would break the count that redrawing relies on. */
function fit(text, limit) {
  let width = 0, result = '';
  for (const part of text.split(/(\x1b\[[0-9;]*m)/)) {
    if (part.startsWith('\x1b[')) { result += part; continue; }
    for (const char of part) if ((width += cells(char)) <= limit) result += char;
  }
  return result;
}

const line = (text = '') => stdout.write(text + '\n');
export const bar = (text = '') => line(text ? `${dim(glyph.bar)}  ${text}` : dim(glyph.bar));
const columns = () => stdout.isTTY ? Math.max(20, stdout.columns || 80) : Infinity;

/** Splits plain text between words so that every line keeps the bar at its left. */
function wrap(text, limit) {
  const lines = [''];
  for (const word of text.split(' ')) {
    const last = lines.at(-1);
    if (last && last.length + 1 + word.length > limit) lines.push(word);
    else lines[lines.length - 1] = last ? `${last} ${word}` : word;
  }
  return lines;
}
const paragraph = (text, style) => { for (const part of wrap(text, columns() - 4)) bar(paint(style, part)); };

/** Names beside their details, or above them when the terminal is too narrow for both. */
function table(rows) {
  // A row without a description, such as cd with a long path, does not push the others apart.
  const width = Math.max(0, ...rows.filter(([, right]) => right).map(([left]) => left.length));
  const beside = rows.every(([, right]) => !right || width + 2 + right.length <= columns() - 4);
  for (const [left, right] of rows) {
    if (beside || !right) bar(right ? `${accent(left.padEnd(width))}  ${dim(right)}` : accent(left));
    else {
      bar(accent(left));
      for (const part of wrap(right, columns() - 6)) bar(`  ${dim(part)}`);
    }
  }
}

export function intro(title, detail) {
  line();
  line(`${accent(glyph.open)}  ${paint('bold', title)}`);
  paragraph(detail, 'dim');
  bar();
}
export const answered = (label, value) => {
  line(`${paint('green', glyph.done)}  ${label}`);
  paragraph(value, 'dim');
  bar();
};
/** Shows `text` while `work` runs, then takes it away. */
export async function during(text, work) {
  if (!stdout.isTTY) return work();
  stdout.write(`${accent(glyph.open)}  ${text}`);
  try { return await work(); }
  finally { stdout.write('\r\x1b[2K'); }
}
export const warn = text => line(`${paint('yellow', glyph.error)}  ${text}`);
export function outro(title, detail) {
  line(`${dim(glyph.end)}  ${paint('green', title)}`);
  for (const part of wrap(detail, columns() - 4)) line(`   ${part}`);
  line();
}
export const cancelled = () => { line(`${paint('red', glyph.cross)}  Cancelled. Nothing was created.`); line(); };

/** Reads keys for a run of questions. Keys typed ahead wait for the question that follows. */
export function openPrompts() {
  const keys = [];
  let waiting = null;
  const receive = (text, key) => {
    const item = { text, ...key };
    if (waiting) { const next = waiting; waiting = null; next(item); } else keys.push(item);
  };
  const ended = () => receive(undefined, { name: 'c', ctrl: true });
  const nextKey = () => keys.length ? Promise.resolve(keys.shift()) : new Promise(done => { waiting = done; });
  emitKeypressEvents(stdin);
  stdin.on('keypress', receive);
  stdin.on('end', ended);
  stdin.setRawMode(true);
  stdin.resume();
  const showCursor = () => stdout.write('\x1b[?25h');
  process.on('exit', showCursor);
  stdout.write('\x1b[?25l');

  /** Draws `view()` and passes keys to `press` until it returns an answer. */
  async function ask(label, view, press) {
    let height = 0;
    const erase = () => { if (height) stdout.write(`\x1b[${height}A\r\x1b[J`); };
    const draw = () => {
      const { lines, error } = view();
      const rows = [`${accent(glyph.open)}  ${paint('bold', label)}`,
        ...lines.map(text => `${accent(glyph.bar)}  ${text}`),
        error ? `${paint('yellow', glyph.error)}  ${paint('yellow', error)}` : accent(glyph.end)];
      const limit = Math.max(20, stdout.columns || 80) - 1;
      erase();
      stdout.write(rows.map(row => fit(row, limit)).join('\n') + '\n');
      height = rows.length;
    };
    stdout.on('resize', draw);
    try {
      for (;;) {
        draw();
        const key = await nextKey();
        if ((key.ctrl && key.name === 'c') || key.name === 'escape') { erase(); throw new Cancelled(); }
        const answer = press(key);
        if (answer) {
          erase();
          answered(label, answer.shown);
          return answer.value;
        }
      }
    } finally { stdout.off('resize', draw); }
  }

  return {
    /** Asks for text. Enter on an empty line takes `initial`. `check` returns a problem to show, or nothing. */
    text({ label, initial, check = () => undefined, clean = value => value }) {
      let value = [], place = 0, error;
      const view = () => {
        const room = Math.max(10, (stdout.columns || 80) - 6);
        const from = Math.max(0, place - room + 1);
        const seen = value.slice(from, from + room);
        const cursor = place - from;
        const shown = value.length
          ? seen.slice(0, cursor).join('') + paint('inverse', seen[cursor] ?? ' ') + seen.slice(cursor + 1).join('')
          : paint('inverse', initial[0]) + dim(initial.slice(1));
        return { lines: [shown], error };
      };
      return ask(label, view, key => {
        if (key.name === 'return' || key.name === 'enter') {
          const answer = value.join('').trim() || initial;
          error = check(answer);
          if (error) return undefined;
          const result = clean(answer);
          return { value: result, shown: result };
        }
        error = undefined;
        if (key.name === 'backspace') { if (place) value.splice(--place, 1); }
        else if (key.name === 'delete') value.splice(place, 1);
        else if (key.name === 'left') place = Math.max(0, place - 1);
        else if (key.name === 'right') place = Math.min(value.length, place + 1);
        else if (key.name === 'home' || (key.ctrl && key.name === 'a')) place = 0;
        else if (key.name === 'end' || (key.ctrl && key.name === 'e')) place = value.length;
        else if (key.ctrl && key.name === 'u') { value = value.slice(place); place = 0; }
        else if (key.name === 'tab') { if (!value.length) { value = [...initial]; place = value.length; } }
        else if (key.text && !key.ctrl && !key.meta && !/[\x00-\x1f\x7f]/.test(key.text)) {
          const typed = [...key.text];
          value.splice(place, 0, ...typed);
          place += typed.length;
        }
        return undefined;
      });
    },

    /** Asks for one of `choices`. The first is selected to begin with. */
    select({ label, choices }) {
      let at = 0;
      const width = Math.max(...choices.map(choice => choice.title.length));
      const view = () => ({ lines: [
        ...choices.map(({ title, hint }, index) => index === at
          ? `${accent(glyph.on)} ${title.padEnd(width)}  ${dim(hint)}`
          : `${dim(glyph.off)} ${dim(title.padEnd(width))}  ${dim(hint)}`),
        dim(unicode ? '↑ ↓ to move, Enter to choose' : 'Up and Down to move, Enter to choose'),
      ] });
      return ask(label, view, key => {
        if (key.name === 'return' || key.name === 'enter') return { value: choices[at].value, shown: choices[at].title };
        if (['up', 'left', 'k'].includes(key.name) || (key.name === 'tab' && key.shift)) at = (at + choices.length - 1) % choices.length;
        else if (['down', 'right', 'j', 'tab'].includes(key.name)) at = (at + 1) % choices.length;
        else if (choices[Number(key.text) - 1]) at = Number(key.text) - 1;
        return undefined;
      });
    },

    close() {
      stdin.off('keypress', receive);
      stdin.off('end', ended);
      stdin.setRawMode(false);
      stdin.pause();
      process.off('exit', showCursor);
      showCursor();
    },
  };
}

/** A titled list under the answers. */
export function section(title, rows, urgent = false) {
  line(`${urgent ? paint('yellow', glyph.error) : paint('green', glyph.done)}  ${paint('bold', title)}`);
  table(rows);
  bar();
}
