// Minimal structured JSON logger. Never log secrets, tokens or request bodies.
export function createLogger(sink = (line) => process.stdout.write(line + '\n')) {
  const write = (level, msg, fields) =>
    sink(JSON.stringify({ t: new Date().toISOString(), level, msg, ...fields }));
  return {
    info: (msg, f = {}) => write('info', msg, f),
    warn: (msg, f = {}) => write('warn', msg, f),
    error: (msg, f = {}) => write('error', msg, f),
  };
}
export const silentLogger = { info() {}, warn() {}, error() {} };
