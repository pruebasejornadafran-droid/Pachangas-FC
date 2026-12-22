// Pega aquí los datos de tu app WEB de Firebase.
// Consola de Firebase -> Configuración del proyecto -> Tus apps -> icono </> (Web).
// (Es normal que esta configuración sea pública en una app web; la seguridad la
// garantizan tus firestore.rules y los Dominios autorizados en Authentication.)

export const firebaseConfig = {
  apiKey: "AIzaSyCDrxpS7i50qe4zx18aRUjcsMSqBHj5j90",
  authDomain: "pachangas-fc.firebaseapp.com",
  projectId: "pachangas-fc",
  storageBucket: "pachangas-fc.firebasestorage.app",
  messagingSenderId: "839833739293",
  appId: "1:839833739293:web:49c8e57cb233314c88e6f4"
};

export const isFirebaseConfigured = () => {
  return (
    firebaseConfig.apiKey &&
    !firebaseConfig.apiKey.startsWith("TU_") &&
    firebaseConfig.appId &&
    !firebaseConfig.appId.startsWith("TU_") &&
    firebaseConfig.messagingSenderId &&
    !firebaseConfig.messagingSenderId.startsWith("TU_")
  );
};
