export function validatePasswordChange(
  currentPassword: string,
  newPassword: string,
  confirmation: string,
): string | null {
  const encoder = new TextEncoder();
  const hasInvalidCharacters = (value: string): boolean =>
    Array.from(value).some((character) => {
      const codePoint = character.codePointAt(0)!;

      return (
        codePoint <= 0x1f ||
        (codePoint >= 0x7f && codePoint <= 0x9f) ||
        (codePoint >= 0xd800 && codePoint <= 0xdfff)
      );
    });

  if (
    !currentPassword ||
    encoder.encode(currentPassword).length > 72 ||
    hasInvalidCharacters(currentPassword)
  ) {
    return "Enter a valid current password.";
  }

  if (
    Array.from(newPassword).length < 6 ||
    encoder.encode(newPassword).length > 72
  ) {
    return "Use at least 6 characters and at most 72 UTF-8 bytes.";
  }

  if (hasInvalidCharacters(newPassword)) {
    return "Password contains invalid characters.";
  }

  if (
    !/[A-Z]/.test(newPassword) ||
    !/[a-z]/.test(newPassword) ||
    !/[0-9]/.test(newPassword)
  ) {
    return "Include an uppercase letter, a lowercase letter and a digit.";
  }

  if (currentPassword === newPassword) {
    return "New password must differ from your current password.";
  }

  if (newPassword !== confirmation) {
    return "New passwords do not match.";
  }

  return null;
}
