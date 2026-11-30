import { Router } from 'express';
import { z } from 'zod';
import { asyncHandler } from '../errors.js';
import { parse } from '../lib/validate.js';

const email = z.string().trim().toLowerCase().email().max(254);
const signupSchema = z.object({ email, password: z.string().min(8).max(128), displayName: z.string().trim().min(1).max(60).optional() });
const loginSchema = z.object({ email, password: z.string().min(1).max(128) });
const refreshSchema = z.object({ refreshToken: z.string().min(10).max(4096) });

export function authRoutes({ auth, limiter }) {
  const r = Router();
  r.use(limiter);
  r.post('/signup', asyncHandler(async (req, res) => {
    const body = parse(signupSchema, req.body);
    res.status(201).json(await auth.signUp(body));
  }));
  r.post('/login', asyncHandler(async (req, res) => {
    const body = parse(loginSchema, req.body);
    res.json(await auth.signIn(body));
  }));
  r.post('/refresh', asyncHandler(async (req, res) => {
    const { refreshToken } = parse(refreshSchema, req.body);
    res.json(await auth.refresh(refreshToken));
  }));
  return r;
}
