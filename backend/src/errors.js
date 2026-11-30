export class HttpError extends Error {
  constructor(status, code, message) {
    super(message);
    this.status = status;
    this.code = code;
  }
}
export const badRequest = (m = 'Invalid request') => new HttpError(400, 'bad_request', m);
export const unauthorized = (m = 'Authentication required') => new HttpError(401, 'unauthorized', m);
export const forbidden = (m = 'You do not have access to this resource') => new HttpError(403, 'forbidden', m);
export const notFound = (m = 'Not found') => new HttpError(404, 'not_found', m);
export const conflict = (m = 'Conflict') => new HttpError(409, 'conflict', m);
export const paymentFailed = (m = 'Payment could not be verified') => new HttpError(400, 'payment_failed', m);
export const invalidKey = () => new HttpError(400, 'invalid_key', 'This key is invalid, expired or has already been used.');

export const asyncHandler = (fn) => (req, res, next) => Promise.resolve(fn(req, res, next)).catch(next);
