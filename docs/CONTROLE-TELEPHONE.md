# Contrôle du téléphone (protocole 2)

Un agent peut prendre la main sur l'écran du téléphone pendant une durée convenue. Rien ne s'ouvre
sans l'accord de la personne sur le téléphone. Le contrat côté serveur est dans
`hobbitton-kit/docs/controle-telephone.md`.

## Ce qu'il faut sur le téléphone

1. **Accepter la demande** : la notification « Contrôle du téléphone » porte Accepter et Refuser.
   Refuser ne fait rien ouvrir. Une demande non traitée expire avec son échéance.
2. **Activer le service d'accessibilité** : Réglages, Accessibilité, « Contrôle du téléphone ».
   Sans lui, chaque commande répond `service_desactive`. Android demande cette activation à la main :
   l'application ne peut pas l'accorder seule.
3. **Autorisations Android** : « Modifier les réglages système » (luminosité, veille, volume) et
   « Accès à la politique de notification » (ne pas déranger). Accordées à la main, comme le service.

## Arrêter le contrôle

- Le bouton **Arrêter** de la notification de contrôle reprend la main : le téléphone envoie `fermer`
  avec la raison `arret_titulaire`, lisible côté serveur (`/etat`, champ `fin`).
- À l'échéance, le contrôle se ferme seul.
- Une coupure réseau ou un changement de Wi-Fi **ne ferme pas** le contrôle : son échéance tient.

## Limites

- Les gestes aux coordonnées passent par la dernière capture ; un écran qui a changé répond `ecran_change`.
- Sous Android 11 (API 30), toute commande d'écran répond `service_desactive`, comme sans service d'accessibilité.
- Les réglages Wi-Fi, Bluetooth, avion, données, NFC et localisation ne se changent pas sans droits
  root : `non_permis_sans_root`.
- Deux captures à moins d'une seconde d'écart sont refusées (`capture_trop_rapide`).
- Une capture trop lourde pour la trame est réduite (qualité, puis taille) jusqu'à passer sous la limite ; elle n'est jamais tronquée.

## Journal

Le téléphone ne garde ni le texte saisi, ni les images, ni le contenu des nœuds : seule la longueur
d'une saisie est retenue dans le journal côté serveur.
