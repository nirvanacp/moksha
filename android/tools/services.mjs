import { manageService } from '../../packages/cli/tools/applet/services.mjs';
const [action, directory, device, application, ...extra] = process.argv.slice(2);
try {
  if (!action || !directory || !device || application !== 'computer.nirvana.moksha.dev' || extra.length) throw new Error('Usage: node android/tools/services.mjs start|status|stop|provision <applet-directory> <adb-device> computer.nirvana.moksha.dev');
  console.log(JSON.stringify(await manageService(action, directory, { device, application })));
} catch (error) { console.error(error.message); process.exitCode = 1; }
