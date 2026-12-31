function fn() {
  return {
    baseUrl: karate.properties['karate.baseUrl'] || 'http://localhost:8080',
    residentToken: karate.properties['karate.residentToken'] || '',
    adminToken: karate.properties['karate.adminToken'] || ''
  };
}
