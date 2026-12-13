const cardNumber = /\p{Nd}(?:[\p{Z}\p{P}\p{Cf}]*\p{Nd}){12}/u;
const credentialLabel = /(?:^|[^a-z])(?:cvv2?|cvc2?|pin|pan|track[12]?|card[ ._-]*number|security[ ._-]*code|api[ ._-]*key|access[ ._-]*token|client[ ._-]*secret|password)(?![a-z])|(?:^|[^a-z])(?:sk|rk)[_-](?:live|test)[_-]|%b[0-9]|;[0-9]+=/i;

export function containsPaymentCredential(value: string | null | undefined): boolean {
  const normalized = value?.normalize('NFKC') ?? '';
  return cardNumber.test(normalized) || credentialLabel.test(normalized);
}

export function isOpaquePaymentReference(value: string, maximum: number): boolean {
  return value.length >= 4 && value.length <= maximum &&
    /^[A-Za-z0-9._-]+$/.test(value) && !containsPaymentCredential(value);
}
