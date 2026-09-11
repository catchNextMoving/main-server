export const terminalStates = new Set(['SUCCEEDED', 'FAILED', 'CANCELLED', 'NEEDS_INPUT']);

export function validateManifest(manifest, users) {
  if (!manifest || !/^[a-z0-9][a-z0-9-]{7,39}$/.test(manifest.runId)
      || manifest.accountTier !== 'FREE' || !Array.isArray(manifest.accounts)
      || !Number.isInteger(users) || users < 1 || users > 64 || manifest.accounts.length < users) {
    throw new Error('Invalid fixture manifest or VU allocation');
  }
  const ids = new Set(), sessions = new Set();
  manifest.accounts.forEach((account, index) => {
    if (!Number.isSafeInteger(account.userId) || account.userId < 1 || ids.has(account.userId)
        || !account.cookie || sessions.has(account.cookie)
        || account.subject !== `loadtest:${manifest.runId}:${index + 1}`) {
      throw new Error('Fixture identities must be distinct and match their run');
    }
    ids.add(account.userId);
    sessions.add(account.cookie);
  });
}

export function matchEvent(event, threadId, userMessageId, requestId) {
  if (event.threadId !== threadId) throw new Error('SSE returned another thread');
  if (event.userMessageId !== userMessageId) return false;
  if (!Number.isSafeInteger(event.requestId) || event.requestId < 1
      || (requestId !== null && event.requestId !== requestId)) throw new Error('SSE request identity changed');
  if (!['PENDING', 'RUNNING', ...terminalStates].includes(event.status)) throw new Error('Unknown SSE status');
  if (terminalStates.has(event.status) && !Number.isFinite(event.completedAt)) throw new Error('Missing SSE completion time');
  return true;
}

export function successfulResult(state) {
  const result = state.assistantContentJson?.resultSet;
  return state.status === 'SUCCEEDED' && Array.isArray(result?.results)
    && Number.isInteger(result.resultCount) && result.resultCount >= 0;
}

export function verifyStatus(status, requestId, threadId, userMessageId) {
  if (status.requestId !== requestId || status.threadId !== threadId || status.userMessageId !== userMessageId) {
    throw new Error('Search status does not match this submission');
  }
  if (!['PENDING', 'RUNNING', ...terminalStates].includes(status.status)) throw new Error('Unknown search status');
  if (terminalStates.has(status.status)
      && (!Number.isFinite(status.completedAt) || !Number.isFinite(status.createdAt)
          || status.completedAt < status.createdAt)) throw new Error('Invalid terminal timestamps');
  return terminalStates.has(status.status);
}

export function multipartText(fields, boundary) {
  return Object.entries(fields).map(([name, value]) =>
    `--${boundary}\r\nContent-Disposition: form-data; name="${name}"\r\n\r\n${value}\r\n`
  ).join('') + `--${boundary}--\r\n`;
}
