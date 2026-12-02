"use strict";

const chai = require("chai");
const chaiHttp = require("chai-http");

chai.use(chaiHttp.default);

module.exports = {
    expect: chai.expect,
    assert: chai.assert,
    request: chaiHttp.request,
};
