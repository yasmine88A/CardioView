import { parseBackendReport } from './backendReport.js'

/** Seul le fichier original est transmis : aucun tri, renommage de colonne ou CSV reconstitue. */
export async function submitCsvImport(file, csv, request, { signal } = {}) {
  if (!file || !csv || file.name !== csv.name || file.size !== csv.size) throw new Error('Le fichier sélectionné a changé. Sélectionnez-le à nouveau.')
  const form = new FormData()
  form.append('file', file)
  let receipt
  let rejected = false
  try {
    receipt = await request('/seances/import', { method: 'POST', body: form, signal })
  } catch (error) {
    if (error.status !== 422) throw error
    receipt = error.payload
    rejected = true
  }
  // Ne pas afficher un succes issu d'un JSON inattendu ou d'un bilan d'un autre fichier.
  if (!receipt || (rejected ? receipt.status !== 'REJECTED' : !['IMPORTED', 'ALREADY_IMPORTED'].includes(receipt.status))) {
    throw new Error('Réponse d’import inattendue. Le résultat de l’envoi n’est pas confirmé ; aucun nouvel envoi automatique.')
  }
  try {
    return { ...parseBackendReport(JSON.stringify(receipt), csv), origin: 'server', name: file.name }
  } catch {
    throw new Error('Bilan serveur incohérent avec le fichier envoyé. Le résultat de l’envoi n’est pas confirmé ; aucun nouvel envoi automatique.')
  }
}

export function importErrorMessage(error) {
  if (error.status === 401) return 'Votre session a expiré. Reconnectez-vous avant de réessayer.'
  if (error.status === 403) return 'Accès refusé ou vérification CSRF échouée. Aucun nouvel envoi automatique.'
  if (error.status === 413) return 'Le fichier dépasse la limite de 10 Mio.'
  if (error.status === 400) return 'Le serveur a refusé les paramètres du fichier.'
  if (error.status === 0 || error.status >= 500 || error.code === 'INVALID_RESPONSE') {
    return 'Connexion au serveur interrompue ou réponse indisponible. Le résultat de l’envoi n’est pas confirmé : il peut avoir été enregistré. Aucun nouvel envoi automatique.'
  }
  return error.message || 'L’importation n’a pas pu être confirmée.'
}
