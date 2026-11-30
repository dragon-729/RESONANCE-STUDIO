// FINAL pricing (paise). Defined here on purpose: clients can never choose a price.
export const PLANS = Object.freeze([
  { id: 'd1', label: '1 Day', days: 1, amountPaise: 200 },
  { id: 'd3', label: '3 Days', days: 3, amountPaise: 1000 },
  { id: 'd7', label: '7 Days', days: 7, amountPaise: 4000 },
  { id: 'd15', label: '15 Days', days: 15, amountPaise: 8000 },
  { id: 'd30', label: '1 Month', days: 30, amountPaise: 9900 },
]);
export const planById = (id) => PLANS.find((p) => p.id === id);
export const CONTRIBUTION = Object.freeze({ suggestedInr: [5, 10, 20, 50, 100, 200], minInr: 1, maxInr: 50000 });
