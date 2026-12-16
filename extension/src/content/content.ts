// Placeholder until Task 7 (OTP field detection and filling). Only the message contract is in place.
chrome.runtime.sendMessage({ type: "field", found: false });
chrome.runtime.onMessage.addListener((msg: { type?: string }, _sender: unknown, reply: (r: unknown) => void) => {
  if (msg?.type === "fill") reply({ filled: false });
});
