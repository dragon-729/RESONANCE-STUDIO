import { paymentsView } from './payments.js';

export default paymentsView({
  title: 'Developer contributions',
  subtitle: 'Voluntary “Support the developer” payments. These never activate premium.',
  fixed: { type: 'contribution' }, showRefund: false, showMessage: true,
});
