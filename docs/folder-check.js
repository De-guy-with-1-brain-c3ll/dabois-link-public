(() => {
  const button = document.querySelector('#check-folder');
  const result = document.querySelector('#folder-result');
  if (typeof window.showDirectoryPicker !== 'function') {
    result.textContent = 'This browser has no folder checker. Open your instance from your launcher or use the paths below.';
    return;
  }

  async function hasEntry(folder, name, kind) {
    try {
      if (kind === 'file') await folder.getFileHandle(name);
      else await folder.getDirectoryHandle(name);
      return true;
    } catch (error) {
      if (error.name === 'NotFoundError' || error.name === 'TypeMismatchError') return false;
      throw error;
    }
  }

  async function inspect(folder) {
    if (folder.name === 'mods') {
      const installed = await hasEntry(folder, 'dabois-link.jar', 'file');
      return installed
        ? 'Found dabois-link.jar in the selected mods folder. Launch your Fabric profile to check it loads.'
        : 'You selected a mods folder. If it belongs to your Fabric profile, drop dabois-link.jar here.';
    }

    if (await hasEntry(folder, 'mods', 'directory')) {
      const mods = await folder.getDirectoryHandle('mods');
      const installed = await hasEntry(mods, 'dabois-link.jar', 'file');
      return installed
        ? 'Found dabois-link.jar under ' + folder.name + '/mods. Launch that Fabric profile to check it loads.'
        : 'Found ' + folder.name + '/mods. If this is your Fabric profile’s game folder, drop dabois-link.jar there.';
    }

    for (const name of ['.minecraft', 'minecraft']) {
      if (await hasEntry(folder, name, 'directory')) {
        const game = await folder.getDirectoryHandle(name);
        const exists = await hasEntry(game, 'mods', 'directory');
        const path = folder.name + '/' + name + '/mods';
        return exists ? 'Found ' + path + '. Open it and drop in dabois-link.jar.'
          : 'Open ' + folder.name + '/' + name + ' and create a mods folder. Drop the JAR inside it.';
      }
    }

    for (const name of ['versions', 'saves', 'resourcepacks', 'logs']) {
      if (await hasEntry(folder, name, 'directory')) {
        return 'This looks like a game folder. If your Fabric profile uses it, create ' + folder.name + '/mods and drop the JAR there.';
      }
    }
    return 'No Minecraft folders found directly inside ' + folder.name + '. Open the Fabric profile’s game folder from your launcher, then select that folder here.';
  }

  button.hidden = false;
  button.addEventListener('click', async () => {
    button.disabled = true;
    try {
      const folder = await window.showDirectoryPicker({ mode: 'read' });
      result.textContent = await inspect(folder);
    } catch (error) {
      result.textContent = error.name === 'AbortError'
        ? 'No folder checked. Reopen the picker or use the launcher steps above.'
        : 'Could not read that folder. Try the game folder from your launcher or use the paths below.';
    } finally {
      button.disabled = false;
    }
  });
})();
