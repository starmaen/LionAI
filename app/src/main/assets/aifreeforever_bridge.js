// aifreeforever_bridge.js

const AIFreeForeverBridge = {
  // 1. إدخال النص في مربع الدردشة
  setInput: function(text) {
    const inputElement = document.querySelector('textarea') || 
                         document.querySelector('div[contenteditable="true"]') ||
                         document.querySelector('input[placeholder*="Ask AI"]');
    if (inputElement) {
      inputElement.value = text;
      inputElement.dispatchEvent(new Event('input', { bubbles: true }));
      return true;
    }
    return false;
  },

  // 2. النقر على زر الإرسال
  sendMessage: function(text) {
    if (this.setInput(text)) {
      setTimeout(() => {
        const sendBtn = document.querySelector('button:has(svg)') || 
                        document.querySelector('button[type="submit"]') ||
                        document.querySelector('.bg-white button');
        if (sendBtn) {
          sendBtn.click();
        }
      }, 300);
    }
  },

  // 3. قراءة أحدث إجابة من النموذج
  getLastResponse: function() {
    const messages = document.querySelectorAll('.message, .chat-response, [class*="prose"]');
    if (messages.length > 0) {
      const lastMessage = messages[messages.length - 1];
      return lastMessage.innerText;
    }
    return null;
  },

  // 4. مراقبة التغييرات (Streaming Response)
  observeResponse: function(callback) {
    const targetNode = document.body;
    const config = { childList: true, subtree: true, characterData: true };
    const observer = new MutationObserver((mutationsList) => {
      const text = this.getLastResponse();
      if (text && typeof callback === 'function') {
        callback(text);
      }
    });
    observer.observe(targetNode, config);
  }
};
