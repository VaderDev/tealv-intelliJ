-- Teal records for the LSP messages the server reads and writes. Only what
-- the server uses is declared: fields it never reads or writes are left out.
-- Payloads arrive untyped from `json.decode` and are cast to these once.

local record lsp
   -- 0-based line, and 0-based column in UTF-16 units.
   record Position
      line: integer
      character: integer
   end

   record Range
      start: Position
      ["end"]: Position
   end

   enum DiagnosticSeverity
      -- Encoded as integers on the wire; see `lsp.severity`.
      "error" "warning"
   end

   record Location
      uri: string
      range: Range
   end

   record SemanticTokens
      data: {integer}
   end

   record Diagnostic
      range: Range
      severity: integer
      source: string
      message: string
   end

   record MarkupContent
      kind: string
      value: string
   end

   record Hover
      contents: MarkupContent
      range: Range
   end

   record CompletionItem
      label: string
      kind: integer -- CompletionItemKind
      detail: string
      documentation: MarkupContent -- filled in by completionItem/resolve
      data: CompletionData
   end

   -- Where a completion item's symbol was declared, for completionItem/resolve.
   record CompletionData
      path: string
      line: integer -- tl's, 1-based
   end

   record ParameterInformation
      label: {integer} -- [start, end) offsets into the signature's label
   end

   record SignatureInformation
      label: string
      parameters: {ParameterInformation}
      activeParameter: integer
   end

   record SignatureHelp
      signatures: {SignatureInformation}
      activeSignature: integer
      activeParameter: integer
   end

   record TextEdit
      range: Range
      newText: string
   end

   record WorkspaceEdit
      changes: {string:{TextEdit}} -- by document uri
   end

   record DocumentHighlight
      range: Range
      kind: integer -- DocumentHighlightKind
   end

   record DocumentSymbol
      name: string
      kind: integer -- SymbolKind
      range: Range
      -- The name, inside `range`.
      selectionRange: Range
      children: {DocumentSymbol}
   end

   record SymbolInformation
      name: string
      kind: integer -- SymbolKind
      -- The name's range.
      location: Location
      containerName: string
   end

   record CodeActionContext
      diagnostics: {Diagnostic}
      only: {string}
   end

   record CodeAction
      title: string
      kind: string
      diagnostics: {Diagnostic}
      edit: WorkspaceEdit
   end

   -- Request and notification params, as the dispatcher casts them.

   record TextDocumentIdentifier
      uri: string
   end

   record TextDocumentItem
      uri: string
      version: integer
      text: string
   end

   record VersionedTextDocumentIdentifier
      uri: string
      version: integer
   end

   record WorkspaceFolder
      uri: string
   end

   record InitializeParams
      rootUri: string
      rootPath: string
      workspaceFolders: {WorkspaceFolder}
      capabilities: any -- read through a path of keys, see server.tl
   end

   record FileEvent
      uri: string
   end

   record DidChangeWatchedFilesParams
      changes: {FileEvent}
   end

   record TextDocumentParams
      textDocument: TextDocumentIdentifier
   end

   record TextDocumentPositionParams
      textDocument: TextDocumentIdentifier
      position: Position
   end

   record ReferenceContext
      includeDeclaration: boolean
   end

   record ReferenceParams
      context: ReferenceContext
   end

   record RenameParams
      newName: string
   end

   record WorkspaceSymbolParams
      query: string
   end

   record CodeActionParams
      textDocument: TextDocumentIdentifier
      context: CodeActionContext
   end

   record DidOpenTextDocumentParams
      textDocument: TextDocumentItem
   end

   record TextDocumentContentChangeEvent
      text: string
   end

   record DidChangeTextDocumentParams
      textDocument: VersionedTextDocumentIdentifier
      contentChanges: {TextDocumentContentChangeEvent}
   end

   -- The editor's indent settings for the file.
   record FormattingOptions
      tabSize: integer
      insertSpaces: boolean
   end

   -- textDocument/formatting, and textDocument/rangeFormatting with `range`.
   record DocumentFormattingParams
      textDocument: TextDocumentIdentifier
      options: FormattingOptions
      range: Range
   end

   -- textDocument/onTypeFormatting: `ch` was typed, `position` is the caret after it.
   record DocumentOnTypeFormattingParams
      textDocument: TextDocumentIdentifier
      position: Position
      ch: string
      options: FormattingOptions
   end

   -- teal/breakpointLines, the server's own request: where breakpoints on
   -- `lines` (1-based) of a .tl or .lua file stop, given its text as the
   -- editor has it.
   record BreakpointLinesParams
      uri: string
      text: string
      lines: {integer}
   end

   severity: {DiagnosticSeverity:integer}
end

lsp.severity = { error = 1, warning = 2 }

return lsp
